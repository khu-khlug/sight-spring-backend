package com.sight.controllers.http

import com.sight.core.auth.Auth
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.exception.BadGatewayException
import com.sight.service.GithubDisconnectionResult
import com.sight.service.UserGithubIntegrationService
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder
import java.util.Locale

@RestController
class GithubIntegrationController(
    private val githubIntegration: UserGithubIntegrationService,
    @Value("\${app.url}") private val appUrl: String,
) {
    @Auth([UserRole.USER, UserRole.MANAGER])
    @ResponseStatus(HttpStatus.OK)
    @PostMapping("/users/@me/github-integration/issue-url")
    fun createGithubAuthorizationUrl(requester: Requester): CreateGithubAuthorizationUrlResponse =
        CreateGithubAuthorizationUrlResponse(githubIntegration.createGithubAuthorizationUrl(requester.userId))

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GetMapping("/users/@me/github-integration/callback")
    fun completeGithubIntegration(
        requester: Requester,
        @RequestParam state: String,
        @RequestParam(required = false) code: String?,
        @RequestParam(required = false) error: String?,
    ): ResponseEntity<Void> {
        val result = githubIntegration.completeGithubIntegration(requester.userId, state, code, error != null)
        val location =
            UriComponentsBuilder.fromUriString(appUrl)
                .pathSegment("member", "integrate-github")
                .queryParam("result", result.name.lowercase(Locale.ROOT))
                .build().toUri()
        return ResponseEntity.status(HttpStatus.FOUND).location(location).build()
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @DeleteMapping("/users/@me/github-integration")
    fun disconnectGithub(requester: Requester): ResponseEntity<Void> =
        when (githubIntegration.disconnectGithub(requester.userId)) {
            GithubDisconnectionResult.PENDING -> ResponseEntity.accepted().build()
            GithubDisconnectionResult.COMPLETE -> ResponseEntity.noContent().build()
            GithubDisconnectionResult.MANUAL -> throw BadGatewayException(
                "SIGHT 연동은 해제되었습니다. GitHub 설정의 Authorized OAuth Apps에서 해당 앱의 승인을 철회해 주세요.",
                mapOf("code" to "GITHUB_MANUAL_REVOCATION_REQUIRED"),
            )
        }
}

data class CreateGithubAuthorizationUrlResponse(val url: String)
