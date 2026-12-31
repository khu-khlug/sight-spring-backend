package com.sight.service

import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.domain.file.FileReference
import com.sight.domain.file.FileReferenceType
import com.sight.domain.file.FileUpload
import com.sight.domain.file.testFileUpload
import com.sight.domain.group.GroupCard
import com.sight.domain.group.GroupFile
import com.sight.domain.group.GroupLogData
import com.sight.domain.group.GroupStatus
import com.sight.domain.group.testGroup
import com.sight.repository.FileUploadRepository
import com.sight.repository.GroupCardRepository
import com.sight.repository.GroupFileRepository
import com.sight.repository.GroupRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.given
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import java.text.Normalizer
import java.time.Instant
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroupCardCoverServiceTest {
    private val groups = mock<GroupRepository>()
    private val cards = mock<GroupCardRepository>()
    private val uploads = mock<FileUploadRepository>()
    private val groupFiles = mock<GroupFileRepository>()
    private val storage = mock<StorageService>()
    private val sizePolicy = mock<FileUploadSizePolicyService>()
    private val uploadChecks = mock<FileUploadCheckService>()
    private val fileReferences = mock<FileReferenceService>()
    private val fileUploads = mock<FileUploadService>()
    private val logs = mock<GroupLogService>()
    private val integerIds = mock<IntegerIdService>()
    private val transactions = mock<PlatformTransactionManager>()
    private val service =
        GroupCardCoverService(
            groups,
            cards,
            uploads,
            groupFiles,
            storage,
            sizePolicy,
            uploadChecks,
            fileReferences,
            fileUploads,
            logs,
            integerIds,
            transactions,
        )

    private val group = testGroup(id = GROUP_ID, status = GroupStatus.PROGRESS)
    private val card = GroupCard(CARD_ID, GROUP_ID, 6L, 2L, "커버 카드", 1L, NOW)
    private val apiPath = "/groups/$GROUP_ID/cards/$CARD_ID/cover-image/upload-link"
    private val upload = testFileUpload(id = "file-1", fileKey = "key-1", uploaderMemberId = MEMBER_ID, apiPath = apiPath)

    @BeforeEach
    fun setUp() {
        given(transactions.getTransaction(any())).willAnswer { SimpleTransactionStatus() }
        given(groups.findLockedById(GROUP_ID)).willReturn(group)
        given(groups.findById(GROUP_ID)).willReturn(Optional.of(group))
        given(cards.findLockedIncludingDeletedById(CARD_ID)).willReturn(card)
        given(cards.findById(CARD_ID)).willReturn(Optional.of(card))
        given(uploads.findById("file-1")).willReturn(Optional.of(upload))
        given(uploads.findForUpdateById("file-1")).willReturn(upload)
        given(storage.isFileExists("key-1")).willReturn(true)
        given(storage.generateUploadUrl(any(), any())).willReturn("https://upload.example/put")
        given(integerIds.nextId()).willReturn(100L)
    }

    @Test
    fun `카드 행이 없을 때만 커버 참조를 정리 대상으로 판단한다`() {
        val reference = FileReference("ref", upload.id, FileReferenceType.GROUP_CARD_COVER, CARD_ID.toString())
        val input = FileCleanupContext(upload, reference, null)
        given(cards.existsById(CARD_ID)).willReturn(true, false)

        assertFalse(service.isCoverFileCleanupTarget(input))
        assertTrue(service.isCoverFileCleanupTarget(input))
    }

    @Test
    fun `업로드 링크를 발급하면 발급 경로와 파일 정보를 담은 기록을 만들고 커버와 그룹 상태는 바꾸지 않는다`() {
        val result = service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, " cover.png ", "IMAGE/PNG", 1024L)

        assertEquals("https://upload.example/put", result.url)
        val saved = argumentCaptor<FileUpload>()
        verify(uploads).saveAndFlush(saved.capture())
        assertEquals(result.fileUploadId, saved.firstValue.id)
        assertEquals(apiPath, saved.firstValue.apiPath)
        assertEquals(MEMBER_ID, saved.firstValue.uploaderMemberId)
        assertEquals("cover.png", saved.firstValue.fileName)
        assertEquals("image/png", saved.firstValue.contentType)
        assertEquals(1024L, saved.firstValue.size)
        val groupFile = argumentCaptor<GroupFile>()
        verify(groupFiles).save(groupFile.capture())
        assertEquals(GROUP_ID, groupFile.firstValue.groupId)
        assertEquals(result.fileUploadId, groupFile.firstValue.fileUploadId)
        verify(sizePolicy).validateSize(1024L, FileReferenceType.GROUP_CARD_COVER)
        verify(uploadChecks).scheduleUploadCheck(eq(result.fileUploadId), any())
        verifyNoInteractions(logs, fileReferences)
        assertEquals(NOW, card.updatedAt)
        verify(groups, never()).findLockedById(any())
        verify(cards, never()).findLockedIncludingDeletedById(any())
    }

    @Test
    fun `중단된 그룹에서도 업로드 링크를 발급하며 그룹 상태는 그대로다`() {
        val stopped = testGroup(id = GROUP_ID, status = GroupStatus.STOP)
        given(groups.findById(GROUP_ID)).willReturn(Optional.of(stopped))

        service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, "cover.png", "image/png", 10L)

        assertEquals(GroupStatus.STOP, stopped.status)
        verify(uploads).saveAndFlush(any<FileUpload>())
    }

    @ParameterizedTest
    @ValueSource(strings = ["image/jpeg", "image/png", "image/webp", "image/gif", "image/avif"])
    fun `허용한 이미지 형식은 발급한다`(contentType: String) {
        service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, "cover", contentType, 10L)

        verify(uploads).saveAndFlush(any<FileUpload>())
    }

    @ParameterizedTest
    @ValueSource(strings = ["image/svg+xml", "image/heic", "image/bmp", "image/tiff", "application/pdf", " "])
    fun `허용하지 않은 형식은 발급하지 않는다`(contentType: String) {
        assertThrows<BadRequestException> {
            service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, "cover", contentType, 10L)
        }

        verify(uploads, never()).saveAndFlush(any<FileUpload>())
        verifyNoInteractions(groupFiles, uploadChecks)
    }

    @Test
    fun `풀어쓴 한글 파일명은 NFC로 합쳐 저장하고 글자 수는 코드 포인트로 센다`() {
        val nfd = Normalizer.normalize("한글 커버.png", Normalizer.Form.NFD)
        assertTrue(nfd != "한글 커버.png")

        service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, nfd, "image/png", 10L)
        // 이모지 255개는 UTF-16으로 510단위지만 255글자이므로 허용한다.
        service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, "😀".repeat(255), "image/png", 10L)

        // 풀어쓴 한글은 합친 뒤 길이로 판단한다. 합치면 255글자, 풀면 510 코드 포인트다.
        val longNfd = Normalizer.normalize("가".repeat(255), Normalizer.Form.NFD)
        service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, longNfd, "image/png", 10L)

        val saved = argumentCaptor<FileUpload>()
        verify(uploads, times(3)).saveAndFlush(saved.capture())
        assertEquals("한글 커버.png", saved.firstValue.fileName)
        val emojiName = saved.secondValue.fileName!!
        assertEquals(255, emojiName.codePointCount(0, emojiName.length))
        assertEquals("가".repeat(255), saved.thirdValue.fileName)
        assertThrows<BadRequestException> {
            service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, "😀".repeat(256), "image/png", 10L)
        }
    }

    @Test
    fun `커버 지정의 파일 아이디가 비었거나 너무 길면 400이다`() {
        listOf("", "  ", "x".repeat(101)).forEach { id ->
            assertThrows<BadRequestException> { service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, id) }
        }

        verifyNoInteractions(logs, fileReferences)
    }

    @Test
    fun `파일명이 비어 있거나 크기가 허용 범위를 벗어나면 발급하지 않는다`() {
        assertThrows<BadRequestException> {
            service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, "  ", "image/png", 10L)
        }
        given(sizePolicy.validateSize(any(), any())).willThrow(BadRequestException("파일 크기가 올바르지 않습니다."))
        assertThrows<BadRequestException> {
            service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, "cover", "image/png", -1L)
        }

        verify(uploads, never()).saveAndFlush(any<FileUpload>())
    }

    @Test
    fun `종료된 그룹과 비활성·삭제된 카드에는 발급하지 않고 다른 그룹의 카드는 404다`() {
        given(groups.findById(GROUP_ID)).willReturn(Optional.of(testGroup(id = GROUP_ID, status = GroupStatus.SUCCESS)))
        assertThrows<BadRequestException> { issue() }

        given(groups.findById(GROUP_ID)).willReturn(Optional.of(group))
        card.changeDisabled(true, NOW)
        assertThrows<BadRequestException> { issue() }

        card.changeDisabled(false, NOW)
        card.delete(NOW)
        assertThrows<BadRequestException> { issue() }

        given(cards.findById(CARD_ID)).willReturn(Optional.of(GroupCard(CARD_ID, 99L, 6L, 2L, "다른 그룹", 1L, NOW)))
        assertThrows<NotFoundException> { issue() }
        given(cards.findById(CARD_ID)).willReturn(Optional.empty())
        assertThrows<NotFoundException> { issue() }
        given(groups.findById(GROUP_ID)).willReturn(Optional.empty())
        assertThrows<NotFoundException> { issue() }

        verify(uploads, never()).saveAndFlush(any<FileUpload>())
    }

    @Test
    fun `업로드한 파일을 커버로 지정하면 참조를 교체하고 완료 표시와 로그를 남기며 중단 그룹을 재개한다`() {
        val stopped = testGroup(id = GROUP_ID, status = GroupStatus.STOP)
        given(groups.findLockedById(GROUP_ID)).willReturn(stopped)
        given(fileReferences.replaceSingleFileReference("file-1", FileReferenceType.GROUP_CARD_COVER, "3"))
            .willReturn(FileReference("ref-1", "file-1", FileReferenceType.GROUP_CARD_COVER, "3"))

        service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1")

        verify(fileReferences).replaceSingleFileReference("file-1", FileReferenceType.GROUP_CARD_COVER, "3")
        verify(fileUploads).markAsUsed(upload)
        verify(logs).createLog(GROUP_ID, MEMBER_ID, GroupLogData.CardCoverAdded(CARD_ID, "커버 카드"))
        assertEquals(GroupStatus.PROGRESS, stopped.status)
        assertTrue(card.updatedAt.isAfter(NOW))
        verify(transactions).commit(any())
    }

    @Test
    fun `R2에 객체가 없으면 업로드 기록을 정리하고 400을 반환하며 기존 커버는 유지한다`() {
        given(storage.isFileExists("key-1")).willReturn(false)

        assertThrows<BadRequestException> { service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1") }

        verify(fileUploads).deleteFileUpload("file-1")
        verify(fileReferences, never()).replaceSingleFileReference(any(), any(), any())
        verify(fileUploads, never()).markAsUsed(any())
        verifyNoInteractions(logs)
        verify(transactions).commit(any())
    }

    @Test
    fun `저장소에서 NoSuchKey가 아닌 오류가 나면 502로 응답하고 아무것도 바꾸지 않는다`() {
        given(storage.isFileExists("key-1")).willThrow(StorageOperationException(StorageFailureReason.TRANSIENT, "오류", null))

        assertThrows<com.sight.core.exception.BadGatewayException> {
            service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1")
        }

        verifyNoInteractions(logs, fileReferences)
        verify(fileUploads, never()).deleteFileUpload(any())
    }

    @Test
    fun `발급 경로·발급자·사용 여부·삭제 표시가 맞지 않거나 기록이 없으면 커버로 지정할 수 없다`() {
        val otherPath = testFileUpload(id = "file-1", uploaderMemberId = MEMBER_ID, apiPath = "/groups/1/cards/4/cover-image/upload-link")
        val otherIssuer = testFileUpload(id = "file-1", uploaderMemberId = 99L, apiPath = apiPath)
        val used = testFileUpload(id = "file-1", uploaderMemberId = MEMBER_ID, apiPath = apiPath, isUploaded = true)
        val deleted = testFileUpload(id = "file-1", uploaderMemberId = MEMBER_ID, apiPath = apiPath, deletedAt = NOW)

        listOf(otherPath, otherIssuer, used, deleted).forEach { invalid ->
            given(uploads.findById("file-1")).willReturn(Optional.of(invalid))
            assertThrows<BadRequestException> { service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1") }
        }
        given(uploads.findById("file-1")).willReturn(Optional.empty())
        assertThrows<BadRequestException> { service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1") }

        verifyNoInteractions(logs, fileReferences)
        verify(storage, never()).isFileExists(any())
    }

    @Test
    fun `종료된 그룹과 비활성·삭제된 카드의 커버는 지정할 수 없다`() {
        given(groups.findById(GROUP_ID)).willReturn(Optional.of(testGroup(id = GROUP_ID, status = GroupStatus.FAIL)))
        assertThrows<BadRequestException> { service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1") }

        given(groups.findById(GROUP_ID)).willReturn(Optional.of(group))
        card.changeDisabled(true, NOW)
        assertThrows<BadRequestException> { service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1") }
        card.changeDisabled(false, NOW)
        card.delete(NOW)
        assertThrows<BadRequestException> { service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1") }

        verifyNoInteractions(logs, fileReferences)
    }

    @Test
    fun `지정 중 카드가 잠금 시점에 바뀌었으면 거부하고 변경하지 않는다`() {
        card.delete(NOW)
        given(cards.findById(CARD_ID)).willReturn(Optional.of(GroupCard(CARD_ID, GROUP_ID, 6L, 2L, "커버 카드", 1L, NOW)))

        assertThrows<BadRequestException> { service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1") }

        verifyNoInteractions(logs, fileReferences)
        verify(fileUploads, never()).markAsUsed(any())
    }

    @Test
    fun `커버를 제거하면 참조를 해제하고 로그를 남기며 중단 그룹을 재개한다`() {
        val stopped = testGroup(id = GROUP_ID, status = GroupStatus.STOP)
        given(groups.findLockedById(GROUP_ID)).willReturn(stopped)
        given(fileReferences.getSingleFileReferenceByReferrer(FileReferenceType.GROUP_CARD_COVER, "3"))
            .willReturn(FileReference("ref-1", "file-1", FileReferenceType.GROUP_CARD_COVER, "3"))

        service.deleteCardCover(GROUP_ID, CARD_ID, MEMBER_ID)

        verify(fileReferences).deleteFileReference("ref-1", FileReferenceType.GROUP_CARD_COVER, "3")
        verify(logs).createLog(GROUP_ID, MEMBER_ID, GroupLogData.CardCoverRemoved(CARD_ID, "커버 카드"))
        assertEquals(GroupStatus.PROGRESS, stopped.status)
        assertTrue(card.updatedAt.isAfter(NOW))
    }

    @Test
    fun `커버가 없는 카드의 커버를 제거해도 아무것도 바꾸지 않는다`() {
        val stopped = testGroup(id = GROUP_ID, status = GroupStatus.STOP)
        given(groups.findLockedById(GROUP_ID)).willReturn(stopped)
        given(fileReferences.getSingleFileReferenceByReferrer(FileReferenceType.GROUP_CARD_COVER, "3")).willReturn(null)

        service.deleteCardCover(GROUP_ID, CARD_ID, MEMBER_ID)

        verify(fileReferences, never()).deleteFileReference(any(), any(), any())
        verifyNoInteractions(logs)
        assertEquals(GroupStatus.STOP, stopped.status)
        assertEquals(NOW, card.updatedAt)
        assertFalse(card.isDeleted)
    }

    @Test
    fun `종료된 그룹과 비활성·삭제된 카드의 커버는 제거할 수 없다`() {
        given(groups.findLockedById(GROUP_ID)).willReturn(testGroup(id = GROUP_ID, status = GroupStatus.SUCCESS))
        assertThrows<BadRequestException> { service.deleteCardCover(GROUP_ID, CARD_ID, MEMBER_ID) }

        given(groups.findLockedById(GROUP_ID)).willReturn(group)
        card.changeDisabled(true, NOW)
        assertThrows<BadRequestException> { service.deleteCardCover(GROUP_ID, CARD_ID, MEMBER_ID) }
        card.changeDisabled(false, NOW)
        card.delete(NOW)
        assertThrows<BadRequestException> { service.deleteCardCover(GROUP_ID, CARD_ID, MEMBER_ID) }

        verifyNoInteractions(logs, fileReferences)
    }

    private fun issue() = service.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, "cover", "image/png", 10L)

    companion object {
        private const val GROUP_ID = 1L
        private const val CARD_ID = 3L
        private const val MEMBER_ID = 7L
        private val NOW = Instant.parse("2026-01-01T00:00:00Z")
    }
}
