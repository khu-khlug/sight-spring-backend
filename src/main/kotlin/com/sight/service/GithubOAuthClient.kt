package com.sight.service

import java.time.Instant

interface GithubOAuthClient {
    fun authorizationUrl(
        state: String,
        challenge: String,
    ): String

    fun exchange(
        code: String,
        verifier: String,
    ): GithubUserTokens

    fun refresh(refreshToken: String): GithubUserTokens

    fun getUserId(accessToken: String): Long

    fun revokeAuthorization(accessToken: String)
}

data class GithubUserTokens(
    val accessToken: String,
    val refreshToken: String,
    val accessExpiresAt: Instant,
    val refreshExpiresAt: Instant,
) {
    override fun toString(): String = "GithubUserTokens(accessExpiresAt=$accessExpiresAt, refreshExpiresAt=$refreshExpiresAt)"
}

internal class GithubCredentialsUnavailable : RuntimeException()
