package com.sight.service

import com.github.f4b6a3.ulid.UlidCreator
import com.sight.core.exception.BadGatewayException
import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.domain.file.FileReferenceType
import com.sight.domain.file.FileUpload
import com.sight.domain.group.Group
import com.sight.domain.group.GroupCard
import com.sight.domain.group.GroupFile
import com.sight.domain.group.GroupLogData
import com.sight.repository.FileUploadRepository
import com.sight.repository.GroupCardRepository
import com.sight.repository.GroupFileRepository
import com.sight.repository.GroupRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.text.Normalizer
import java.time.Instant

@Service
class GroupCardCoverService(
    private val groups: GroupRepository,
    private val cards: GroupCardRepository,
    private val uploads: FileUploadRepository,
    private val groupFiles: GroupFileRepository,
    private val storage: StorageService,
    private val sizePolicy: FileUploadSizePolicyService,
    private val uploadChecks: FileUploadCheckService,
    private val fileReferences: FileReferenceService,
    private val fileUploads: FileUploadService,
    private val logs: GroupLogService,
    private val integerIds: IntegerIdService,
    transactionManager: PlatformTransactionManager,
) {
    private val writeTransaction = TransactionTemplate(transactionManager)

    // 삭제 표시된 카드는 복구할 수 있으므로 카드 행이 남아 있으면 커버를 유지한다.
    @PeriodicFileCleanup(FileReferenceType.GROUP_CARD_COVER)
    @Transactional(readOnly = true)
    fun isCoverFileCleanupTarget(context: FileCleanupContext): Boolean {
        val cardId = context.reference.referrerId.toLongOrNull() ?: return false
        return !cards.existsById(cardId)
    }

    // 발급만으로 카드 커버는 바뀌지 않으며 그룹 상태·최근 활동 일시·로그도 건드리지 않는다. 중단 그룹에서도 발급한다.
    @Transactional
    fun createCardCoverUploadLink(
        groupId: Long,
        cardId: Long,
        memberId: Long,
        fileName: String,
        contentType: String,
        size: Long,
    ): UploadLinkResult {
        // 발급은 그룹·카드를 바꾸지 않으므로 잠그지 않는다. 그 사이 상태가 바뀌어도 커버 지정에서 잠근 뒤 다시 검증한다.
        getEditableCard(groupId, cardId)
        // 맥OS 등에서 올라오는 풀어쓴 한글(NFD)을 합쳐 저장하고, 글자 수는 DB 컬럼과 같은 코드 포인트 기준으로 센다.
        val normalizedName = Normalizer.normalize(fileName, Normalizer.Form.NFC).trim()
        if (normalizedName.isEmpty() || normalizedName.codePointCount(0, normalizedName.length) > FILE_NAME_MAX_LENGTH) {
            throw BadRequestException("파일명은 1자 이상 ${FILE_NAME_MAX_LENGTH}자 이하여야 합니다.")
        }
        val normalizedContentType = contentType.trim().lowercase()
        if (normalizedContentType !in ALLOWED_CONTENT_TYPES) throw BadRequestException("허용하지 않는 이미지 형식입니다.")
        sizePolicy.validateSize(size, FileReferenceType.GROUP_CARD_COVER)

        val fileId = UlidCreator.getUlid().toString()
        val fileKey = UlidCreator.getUlid().toString()
        val uploadUrl =
            try {
                storage.generateUploadUrl(fileKey, size)
            } catch (_: StorageOperationException) {
                throw BadGatewayException("카드 커버 이미지 업로드 주소를 발급할 수 없습니다.")
            }
        if (uploadUrl.isBlank()) throw BadGatewayException("카드 커버 이미지 업로드 주소를 발급할 수 없습니다.")
        val upload =
            FileUpload(
                id = fileId,
                fileKey = fileKey,
                uploaderMemberId = memberId,
                apiPath = GroupFilePaths.cardCoverUploadApiPath(groupId, cardId),
                fileName = normalizedName,
                size = size,
                contentType = normalizedContentType,
                createdAt = Instant.now(),
            )
        uploads.saveAndFlush(upload)
        groupFiles.save(GroupFile(integerIds.nextId(), groupId, fileId))
        // 제출 전에 객체가 올라와 있어도 완료 표시는 제출할 때 남기므로, 확인 예약은 객체가 없을 때만 정리한다.
        uploadChecks.scheduleUploadCheck(fileId, upload.uploadCheckAt)
        return UploadLinkResult(url = uploadUrl, fileKey = fileKey, fileUploadId = fileId)
    }

    // R2 확인은 잠금 없이 트랜잭션 밖에서 하고, 잠근 뒤 같은 검증을 다시 해 결과를 반영한다.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun updateCardCover(
        groupId: Long,
        cardId: Long,
        memberId: Long,
        fileUploadId: String,
    ) {
        if (!FileUpload.isValidId(fileUploadId)) throw BadRequestException("파일 아이디 형식이 올바르지 않습니다.")
        val apiPath = GroupFilePaths.cardCoverUploadApiPath(groupId, cardId)
        getEditableCard(groupId, cardId)
        val upload = requireAvailable(uploads.findById(fileUploadId).orElse(null), memberId, apiPath)
        val isObjectUploaded = isObjectUploaded(upload.fileKey)

        val isApplied =
            writeTransaction.execute {
                val (lockedGroup, card) = getLockedEditableCard(groupId, cardId)
                val lockedUpload = requireAvailable(uploads.findForUpdateById(fileUploadId), memberId, apiPath)
                if (!isObjectUploaded) {
                    // 업로드 기록 삭제 표시는 커밋돼야 하므로 예외 대신 결과로 돌려준 뒤 커밋 후 요청을 거부한다.
                    fileUploads.deleteFileUpload(lockedUpload.id)
                    return@execute false
                }
                val now = Instant.now()
                // 기존 커버의 교체와 이전 파일의 삭제 표시는 같은 트랜잭션에서 처리하고, R2 삭제는 커밋 후 이뤄진다.
                fileReferences.replaceSingleFileReference(lockedUpload.id, FileReferenceType.GROUP_CARD_COVER, card.id.toString())
                fileUploads.markAsUsed(lockedUpload)
                card.changeCover(now)
                lockedGroup.resumeByActivity()
                lockedGroup.recordActivity(now)
                logs.createLog(groupId, memberId, GroupLogData.CardCoverAdded(card.id, card.title))
                true
            }
        if (isApplied != true) throw BadRequestException("업로드된 파일을 찾을 수 없습니다.")
    }

    @Transactional
    fun deleteCardCover(
        groupId: Long,
        cardId: Long,
        memberId: Long,
    ) {
        val (group, card) = getLockedEditableCard(groupId, cardId)
        val reference = fileReferences.getSingleFileReferenceByReferrer(FileReferenceType.GROUP_CARD_COVER, card.id.toString())
        val now = Instant.now()
        if (!card.removeCover(now, hasCover = reference != null)) return
        // 커버 해제와 업로드 기록의 삭제 표시를 한 트랜잭션에서 처리하며 R2 객체는 커밋 후 지운다.
        val cover = requireNotNull(reference)
        fileReferences.deleteFileReference(cover.id, cover.referenceType, cover.referrerId)
        group.resumeByActivity()
        group.recordActivity(now)
        logs.createLog(group.id, memberId, GroupLogData.CardCoverRemoved(card.id, card.title))
    }

    private fun getLockedEditableCard(
        groupId: Long,
        cardId: Long,
    ): Pair<Group, GroupCard> {
        val group = groups.findLockedById(groupId) ?: throw NotFoundException("그룹을 찾을 수 없습니다.")
        val card =
            cards.findLockedIncludingDeletedById(cardId)?.takeIf { it.groupId == groupId }
                ?: throw NotFoundException("카드를 찾을 수 없습니다.")
        requireEditable(group, card)
        return group to card
    }

    // 잠금 없이 확인한다. 카드를 바꾸는 쓰기에는 getLockedEditableCard를 쓴다.
    private fun getEditableCard(
        groupId: Long,
        cardId: Long,
    ) {
        val group = groups.findById(groupId).orElseThrow { NotFoundException("그룹을 찾을 수 없습니다.") }
        val card =
            cards.findById(cardId).orElse(null)?.takeIf { it.groupId == groupId }
                ?: throw NotFoundException("카드를 찾을 수 없습니다.")
        requireEditable(group, card)
    }

    private fun requireEditable(
        group: Group,
        card: GroupCard,
    ) {
        if (group.status.isEnded) throw BadRequestException("종료된 그룹입니다.")
        try {
            card.requireEditable()
        } catch (e: IllegalArgumentException) {
            throw BadRequestException(e.message ?: "변경할 수 없는 카드입니다.")
        }
    }

    // 업로드 기록 존재, 발급 경로(용도와 대상 카드), 발급자, 미사용, 삭제 표시 없음을 확인한다.
    private fun requireAvailable(
        upload: FileUpload?,
        memberId: Long,
        apiPath: String,
    ): FileUpload =
        upload?.takeIf { it.apiPath == apiPath && it.isIssuedBy(memberId) && !it.isUploaded && !it.isDeleted }
            ?: throw BadRequestException("커버 이미지로 사용할 수 없는 파일입니다.")

    private fun isObjectUploaded(fileKey: String): Boolean =
        try {
            storage.isFileExists(fileKey)
        } catch (e: StorageOperationException) {
            if (e.reason == StorageFailureReason.NO_SUCH_KEY) false else throw BadGatewayException("파일 저장소에서 업로드를 확인할 수 없습니다.")
        }

    companion object {
        private const val FILE_NAME_MAX_LENGTH = 255
        private val ALLOWED_CONTENT_TYPES = setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/avif")
    }
}
