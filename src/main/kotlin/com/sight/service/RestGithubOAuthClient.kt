package com.sight.service

import com.fasterxml.jackson.databind.JsonNode
import com.sight.config.GithubOAuthSettings
import com.sight.core.exception.BadGatewayException
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestTemplate
import org.springframework.web.util.UriComponentsBuilder
import java.time.Instant

@Component
class RestGithubOAuthClient(
    @Qualifier("githubRestTemplate") private val http: RestTemplate,
    private val settings: GithubOAuthSettings,
) : GithubOAuthClient {
    override fun authorizationUrl(
        state: String,
        challenge: String,
    ): String =
        UriComponentsBuilder.fromUriString("https://github.com/login/oauth/authorize")
            .queryParam("client_id", "{clientId}")
            .queryParam("redirect_uri", "{callback}")
            // repo: 회원이 접근할 수 있는 비공개 저장소 조회, offline_access: 만료되는 접근 토큰과 갱신 토큰 발급
            .queryParam("scope", "$REPOSITORY_SCOPE offline_access")
            .queryParam("state", state)
            .queryParam("code_challenge", challenge)
            .queryParam("code_challenge_method", "S256")
            .encode()
            .buildAndExpand(settings.clientId, settings.callbackUrl)
            .toUriString()

    override fun exchange(
        code: String,
        verifier: String,
    ): GithubUserTokens =
        tokenRequest(
            requireRepositoryScope = true,
            "code" to code,
            "code_verifier" to verifier,
            "redirect_uri" to settings.callbackUrl,
        )

    override fun refresh(refreshToken: String): GithubUserTokens =
        tokenRequest(requireRepositoryScope = false, "grant_type" to "refresh_token", "refresh_token" to refreshToken)

    override fun getUserId(accessToken: String): Long =
        externalRequest {
            val response =
                http.exchange(
                    "https://api.github.com/user",
                    HttpMethod.GET,
                    HttpEntity<Void>(apiHeaders().apply { setBearerAuth(accessToken) }),
                    JsonNode::class.java,
                )
            response.body?.path("id")?.longValue()?.takeIf { it > 0 }
                ?: throw BadGatewayException("GitHub 사용자 정보를 확인할 수 없습니다.")
        }

    override fun revokeAuthorization(accessToken: String) {
        externalRequest {
            val headers =
                apiHeaders().apply {
                    setBasicAuth(settings.clientId, settings.clientSecret)
                    contentType = MediaType.APPLICATION_JSON
                }
            val response =
                http.exchange(
                    "https://api.github.com/applications/{clientId}/grant",
                    HttpMethod.DELETE,
                    HttpEntity(mapOf("access_token" to accessToken), headers),
                    Void::class.java,
                    settings.clientId,
                )
            if (response.statusCode.value() != 204) throw BadGatewayException("GitHub 연동 권한을 회수할 수 없습니다.")
        }
    }

    private fun tokenRequest(
        requireRepositoryScope: Boolean,
        vararg parameters: Pair<String, String>,
    ): GithubUserTokens {
        val form =
            LinkedMultiValueMap<String, String>().apply {
                add("client_id", settings.clientId)
                add("client_secret", settings.clientSecret)
                parameters.forEach { (key, value) -> add(key, value) }
            }
        val headers =
            HttpHeaders().apply {
                contentType = MediaType.APPLICATION_FORM_URLENCODED
                accept = listOf(MediaType.APPLICATION_JSON)
            }
        val body =
            try {
                http.postForObject("https://github.com/login/oauth/access_token", HttpEntity(form, headers), JsonNode::class.java)
            } catch (exception: HttpStatusCodeException) {
                val error = runCatching { exception.getResponseBodyAs(JsonNode::class.java)?.path("error")?.asText() }.getOrNull()
                if (error == "bad_refresh_token") throw GithubCredentialsUnavailable()
                throw BadGatewayException("GitHub 토큰을 발급할 수 없습니다.")
            } catch (_: RestClientException) {
                throw BadGatewayException("GitHub 토큰을 발급할 수 없습니다.")
            } ?: throw BadGatewayException("GitHub 토큰 응답이 비어 있습니다.")
        if (body.path("error").asText() == "bad_refresh_token") throw GithubCredentialsUnavailable()
        val accessToken = body.path("access_token").asText()
        val refreshToken = body.path("refresh_token").asText()
        val accessLifetime = body.path("expires_in").asLong()
        val refreshLifetime = body.path("refresh_token_expires_in").asLong()
        if (accessToken.isBlank() || refreshToken.isBlank() || accessLifetime <= 0 || refreshLifetime <= 0) {
            throw BadGatewayException("GitHub 토큰을 발급할 수 없습니다.")
        }
        // 회원은 승인 화면에서 요청 범위를 줄일 수 있다. repo가 빠진 토큰으로는 비공개 저장소를 조회할 수 없으므로 연동하지 않는다.
        val grantedScopes = body.path("scope").asText().split(',').map(String::trim)
        if (requireRepositoryScope && REPOSITORY_SCOPE !in grantedScopes) {
            throw BadGatewayException("GitHub 저장소 접근 권한(repo)이 승인되지 않았습니다.")
        }
        val now = Instant.now()
        return GithubUserTokens(accessToken, refreshToken, now.plusSeconds(accessLifetime), now.plusSeconds(refreshLifetime))
    }

    private fun apiHeaders() =
        HttpHeaders().apply {
            accept = listOf(MediaType.valueOf("application/vnd.github+json"))
            set("X-GitHub-Api-Version", "2022-11-28")
        }

    private fun <T> externalRequest(request: () -> T): T =
        try {
            request()
        } catch (_: RestClientException) {
            throw BadGatewayException("GitHub 계정 연동 요청에 실패했습니다.")
        }

    companion object {
        private const val REPOSITORY_SCOPE = "repo"
    }
}
