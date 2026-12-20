package com.sight.controllers.http.dto

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.databind.JsonNode
import com.sight.core.exception.BadRequestException

data class CreateGroupCardCoverUploadLinkRequest(
    val fileName: String,
    val contentType: String,
    val size: Long,
) {
    companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        fun from(body: JsonNode): CreateGroupCardCoverUploadLinkRequest {
            // 값의 내용(공백·길이·허용 형식)은 서비스 한 곳에서만 검증한다.
            val fileName =
                body["fileName"]?.takeIf { it.isTextual }?.asText()
                    ?: throw BadRequestException("파일명은 필수 문자열입니다.")
            val contentType =
                body["contentType"]?.takeIf { it.isTextual }?.asText()
                    ?: throw BadRequestException("MIME 타입은 필수 문자열입니다.")
            val size =
                body["size"]?.takeIf { it.isIntegralNumber && it.canConvertToLong() }?.longValue()
                    ?: throw BadRequestException("파일 크기는 필수 정수입니다.")
            return CreateGroupCardCoverUploadLinkRequest(fileName, contentType, size)
        }
    }
}
