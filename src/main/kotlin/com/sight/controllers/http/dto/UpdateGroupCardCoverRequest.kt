package com.sight.controllers.http.dto

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.databind.JsonNode
import com.sight.core.exception.BadRequestException

data class UpdateGroupCardCoverRequest(
    val fileUploadId: String,
) {
    companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        fun from(body: JsonNode): UpdateGroupCardCoverRequest {
            val fileUploadId =
                body["fileUploadId"]?.takeIf { it.isTextual }?.asText()
                    ?: throw BadRequestException("fileUploadId 문자열이 필요합니다.")
            return UpdateGroupCardCoverRequest(fileUploadId)
        }
    }
}
