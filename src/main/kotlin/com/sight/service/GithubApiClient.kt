package com.sight.service

import com.fasterxml.jackson.databind.JsonNode

interface GithubApiClient {
    fun get(
        url: String,
        etag: String?,
        personalAccessToken: String? = null,
    ): GithubApiResponse
}

data class GithubApiResponse(
    val statusCode: Int,
    val body: JsonNode?,
    val etag: String?,
    val hasNextPage: Boolean,
    val retryAfterSeconds: Long?,
    val rateLimitRemaining: Long?,
    val rateLimitResetEpochSeconds: Long?,
)
