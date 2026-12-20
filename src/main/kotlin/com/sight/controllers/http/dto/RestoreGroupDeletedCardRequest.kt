package com.sight.controllers.http.dto

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.databind.JsonNode
import com.sight.core.exception.BadRequestException
import com.sight.core.id.IntegerId

data class RestoreGroupDeletedCardRequest(
    @field:IntegerId
    val targetListId: String,
) {
    companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        fun from(node: JsonNode): RestoreGroupDeletedCardRequest {
            val value =
                node["targetListId"]?.takeIf { it.isTextual }?.asText()
                    ?: throw BadRequestException("targetListId 문자열이 필요합니다.")
            return RestoreGroupDeletedCardRequest(value)
        }
    }
}
