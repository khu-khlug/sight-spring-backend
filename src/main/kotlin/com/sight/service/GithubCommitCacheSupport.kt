package com.sight.service

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.sight.core.exception.BadGatewayException
import com.sight.core.exception.InternalServerErrorException
import org.springframework.stereotype.Service

@Service
class GithubCommitCacheSupport(
    private val objectMapper: ObjectMapper,
) {
    fun parsePage(
        body: JsonNode,
        hasNext: Boolean,
    ): CommitPage {
        if (!body.isArray) throw BadGatewayException("GitHub 커밋 응답이 올바르지 않습니다.")
        val commits =
            body.map { item ->
                val sha = item.path("sha").asText()
                val message = item.path("commit").path("message").asText()
                val treeSha = item.path("commit").path("tree").path("sha").asText()
                if (sha.isBlank() || treeSha.isBlank()) {
                    throw BadGatewayException("GitHub 커밋 응답이 올바르지 않습니다.")
                }
                CommitSummary(sha, message, treeSha)
            }
        return CommitPage(hasNext = hasNext, commits = commits)
    }

    fun decode(content: String): List<CommitPage?> =
        try {
            objectMapper.readValue(content, object : TypeReference<List<CommitPage?>>() {})
        } catch (exception: JsonProcessingException) {
            throw BadGatewayException("저장된 GitHub 브랜치 캐시를 읽을 수 없습니다.")
        }

    fun serialize(pages: List<CommitPage?>): String =
        try {
            objectMapper.writeValueAsString(pages)
        } catch (exception: JsonProcessingException) {
            throw InternalServerErrorException("GitHub 응답을 캐시에 저장할 수 없습니다.")
        }
}
