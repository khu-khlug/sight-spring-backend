package com.sight.service

import com.fasterxml.jackson.databind.JsonNode
import com.sight.core.exception.BadGatewayException
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.web.client.RestTemplateBuilder
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestTemplate
import java.net.URI
import java.time.Duration

@Component
class RestGithubApiClient(
    restTemplateBuilder: RestTemplateBuilder,
    @Value("\${github.api-token:}") private val publicToken: String,
) : GithubApiClient {
    private val restTemplate: RestTemplate =
        restTemplateBuilder
            .setConnectTimeout(Duration.ofSeconds(5))
            .setReadTimeout(Duration.ofSeconds(15))
            .build()

    override fun get(
        url: String,
        etag: String?,
        personalAccessToken: String?,
    ): GithubApiResponse {
        val token = personalAccessToken ?: publicToken
        if (token.isBlank()) {
            throw BadGatewayException("GitHub 공용 토큰이 설정되지 않았습니다.")
        }

        val headers =
            HttpHeaders().apply {
                setBearerAuth(token)
                accept = listOf(MediaType.valueOf("application/vnd.github+json"))
                set("X-GitHub-Api-Version", API_VERSION)
                if (etag != null) set(HttpHeaders.IF_NONE_MATCH, etag)
            }

        return try {
            val response =
                restTemplate.exchange(
                    URI(url),
                    HttpMethod.GET,
                    HttpEntity<Void>(headers),
                    JsonNode::class.java,
                )
            GithubApiResponse(
                statusCode = response.statusCode.value(),
                body = response.body,
                etag = response.headers.getETag(),
                hasNextPage = response.headers.getFirst(HttpHeaders.LINK)?.contains("rel=\"next\"") == true,
                retryAfterSeconds = response.headers.getFirst(HttpHeaders.RETRY_AFTER)?.toLongOrNull(),
                rateLimitRemaining = response.headers.getFirst("X-RateLimit-Remaining")?.toLongOrNull(),
                rateLimitResetEpochSeconds = response.headers.getFirst("X-RateLimit-Reset")?.toLongOrNull(),
            )
        } catch (exception: HttpStatusCodeException) {
            GithubApiResponse(
                statusCode = exception.statusCode.value(),
                body = null,
                etag = exception.responseHeaders?.getETag(),
                hasNextPage = exception.responseHeaders?.getFirst(HttpHeaders.LINK)?.contains("rel=\"next\"") == true,
                retryAfterSeconds = exception.responseHeaders?.getFirst(HttpHeaders.RETRY_AFTER)?.toLongOrNull(),
                rateLimitRemaining = exception.responseHeaders?.getFirst("X-RateLimit-Remaining")?.toLongOrNull(),
                rateLimitResetEpochSeconds = exception.responseHeaders?.getFirst("X-RateLimit-Reset")?.toLongOrNull(),
            )
        } catch (exception: ResourceAccessException) {
            throw BadGatewayException("GitHub 저장소 조회에 실패했습니다.")
        } catch (exception: IllegalArgumentException) {
            throw BadGatewayException("GitHub 저장소 조회 주소가 올바르지 않습니다.")
        }
    }

    companion object {
        private const val API_VERSION = "2022-11-28"
    }
}
