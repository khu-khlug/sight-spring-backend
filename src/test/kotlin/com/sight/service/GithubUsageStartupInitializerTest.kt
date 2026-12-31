package com.sight.service

import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify

class GithubUsageStartupInitializerTest {
    private val githubApiUsageService = mock<GithubApiUsageService>()
    private val githubPublicApiUsageService = mock<GithubPublicApiUsageService>()
    private val initializer =
        GithubUsageStartupInitializer(
            githubApiUsageService = githubApiUsageService,
            githubPublicApiUsageService = githubPublicApiUsageService,
        )

    @Test
    fun `서버 시작 시 회원과 공용 호출량의 남은 예약을 초기화한다`() {
        initializer.resetPendingReservations()

        verify(githubApiUsageService).resetPendingReservations()
        verify(githubPublicApiUsageService).resetPendingReservations()
    }
}
