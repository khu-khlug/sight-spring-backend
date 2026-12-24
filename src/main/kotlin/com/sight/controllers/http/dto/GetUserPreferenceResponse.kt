package com.sight.controllers.http.dto

data class GetUserPreferenceResponse(
    val usePersonalGithubUsage: Boolean,
    val githubConnected: Boolean,
)
