package com.sight.service

import com.sight.repository.FileUploadRepository
import com.sight.repository.GroupRecordFileRepository
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.TaskScheduler
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

@Service
class GroupRecordUploadService(
    private val fileUploadRepository: FileUploadRepository,
    private val recordFileRepository: GroupRecordFileRepository,
    private val storage: StorageService,
    private val fileReferenceService: FileReferenceService,
    private val deletions: FileUploadDeletionService,
    @Qualifier("groupRecordUploadTaskScheduler") private val scheduler: TaskScheduler,
    transactionManager: PlatformTransactionManager,
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val transaction =
        TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }

    fun scheduleUploadCheck(
        groupId: Long,
        fileId: String,
        at: Instant,
    ) {
        check(
            TransactionSynchronizationManager.isActualTransactionActive() && TransactionSynchronizationManager.isSynchronizationActive(),
        ) {
            "업로드 확인 예약에는 파일을 저장하는 트랜잭션이 필요합니다."
        }
        // 예약 등록 실패는 발급을 롤백하고, 발급 롤백 시에는 메모리의 예약도 취소한다.
        val task =
            checkNotNull(scheduler.schedule({ checkUpload(groupId, fileId) }, at)) {
                "기록 첨부 업로드 확인을 예약할 수 없습니다."
            }
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCompletion(status: Int) {
                    if (status != TransactionSynchronization.STATUS_COMMITTED) task.cancel(false)
                }
            },
        )
    }

    private fun checkUpload(
        groupId: Long,
        fileId: String,
    ) {
        try {
            transaction.executeWithoutResult {
                val fileUpload = fileUploadRepository.findForUpdateById(fileId) ?: return@executeWithoutResult
                if (fileUpload.isDeleted || fileUpload.isUploaded || fileUpload.uploadCheckAt.isAfter(Instant.now())) {
                    return@executeWithoutResult
                }
                // 기록 첨부 발급 경로로 발급된 업로드만 완료 표시하거나 정리한다.
                // 다른 용도의 업로드는 기록 첨부 연결이 없어 정리 분기에서 파일 자체가 삭제되므로 정리도 하지 않는다.
                if (fileUpload.apiPath != GroupFilePaths.recordAttachmentApiPath(groupId)) {
                    logger.error("기록 첨부 발급 경로가 아닌 업로드의 확인 예약: groupId={}, fileId={}", groupId, fileId)
                    return@executeWithoutResult
                }
                val exists =
                    try {
                        storage.isFileExists(fileUpload.fileKey)
                    } catch (e: StorageOperationException) {
                        if (e.reason != StorageFailureReason.NO_SUCH_KEY) throw e
                        false
                    }
                if (exists) {
                    fileUpload.markUploaded()
                    return@executeWithoutResult
                }

                val attachments = recordFileRepository.findByFileUploadIdOrderById(fileId)
                recordFileRepository.deleteAll(attachments.map { it.recordFile })
                recordFileRepository.flush()
                attachments.forEach { attachment ->
                    fileReferenceService.deleteFileReference(
                        attachment.fileReference.id,
                        attachment.fileReference.referenceType,
                        attachment.fileReference.referrerId,
                    )
                }
                if (attachments.isEmpty()) deletions.deleteFileUpload(fileId)
            }
        } catch (e: Exception) {
            logger.error("기록 첨부 업로드 확인 실패: fileId={}", fileId, e)
        }
    }
}
