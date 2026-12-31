package com.sight.service

internal object GroupFilePaths {
    fun recordAttachmentApiPath(groupId: Long): String = "/groups/$groupId/records/files"

    // 업로드 기록에 저장하는 발급 경로. 제출할 때 용도와 대상 카드가 맞는지 확인하는 기준이다.
    fun cardCoverUploadApiPath(
        groupId: Long,
        cardId: Long,
    ): String = "/groups/$groupId/cards/$cardId/cover-image/upload-link"

    fun fileUrl(
        groupId: Long,
        fileId: String,
    ): String = "/groups/$groupId/files/$fileId"
}
