package com.sight.service

import com.fasterxml.jackson.databind.node.NullNode
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.given
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify

class GithubApiFetcherTest {
    private val githubApiClient = mock<GithubApiClient>()
    private val githubApiUsageService = mock<GithubApiUsageService>()
    private val githubPublicApiUsageService = mock<GithubPublicApiUsageService>()
    private val githubRefreshLimitService = mock<GithubRefreshLimitService>()
    private val githubRequestScheduler = mock<GithubRequestScheduler>()
    private val userGithubIntegrationService = mock<UserGithubIntegrationService>()
    private val fetcher =
        GithubApiFetcher(
            githubApiClient = githubApiClient,
            githubApiUsageService = githubApiUsageService,
            githubPublicApiUsageService = githubPublicApiUsageService,
            githubRefreshLimitService = githubRefreshLimitService,
            githubRequestScheduler = githubRequestScheduler,
            userGithubIntegrationService = userGithubIntegrationService,
        )

    @Test
    fun `회원 호출량 정리 실패 후에도 공용 호출량 정리와 요청 허가 해제를 실행한다`() {
        given(githubRequestScheduler.acquire()).willReturn(PERMIT_ID)
        given(githubApiClient.get(URL, null)).willReturn(response())
        doThrow(IllegalStateException("회원 호출량 정리 실패"))
            .`when`(githubApiUsageService)
            .settle(MEMBER_ID, consumed = true)

        assertThrows<IllegalStateException> {
            fetcher.get(MEMBER_ID, URL, etag = null)
        }

        verify(githubPublicApiUsageService).settle(
            consumed = true,
            remaining = null,
            resetEpochSeconds = null,
        )
        verify(githubRequestScheduler).release(PERMIT_ID)
    }

    private fun response(): GithubApiResponse =
        GithubApiResponse(
            statusCode = 200,
            body = NullNode.instance,
            etag = null,
            hasNextPage = false,
            retryAfterSeconds = null,
            rateLimitRemaining = null,
            rateLimitResetEpochSeconds = null,
        )

    companion object {
        private const val MEMBER_ID = 10L
        private const val PERMIT_ID = 20L
        private const val URL = "https://api.github.com/repos/sight/demo"
    }
}
