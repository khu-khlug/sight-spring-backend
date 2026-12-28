package com.sight.service

import jakarta.annotation.PostConstruct
import org.springframework.stereotype.Component

@Component
class GithubUsageStartupInitializer(
    private val githubApiUsageService: GithubApiUsageService,
    private val githubPublicApiUsageService: GithubPublicApiUsageService,
) {
    @PostConstruct
    fun resetPendingReservations() {
        githubApiUsageService.resetPendingReservations()
        githubPublicApiUsageService.resetPendingReservations()
    }
}
