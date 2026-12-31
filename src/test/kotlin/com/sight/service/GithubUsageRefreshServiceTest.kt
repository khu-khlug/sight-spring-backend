package com.sight.service

import com.sight.domain.github.GithubApiUsage
import com.sight.domain.github.GithubFetchControl
import com.sight.domain.github.GithubPublicApiUsage
import com.sight.domain.member.Member
import com.sight.repository.GithubApiUsageRepository
import com.sight.repository.GithubEntityRefreshRepository
import com.sight.repository.GithubFetchControlRepository
import com.sight.repository.GithubFetchPermitRepository
import com.sight.repository.GithubPublicApiUsageRepository
import com.sight.repository.MemberRepository
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.given
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import java.time.Instant

class GithubUsageRefreshServiceTest {
    private val githubApiUsageRepository = mock<GithubApiUsageRepository>()
    private val githubPublicApiUsageRepository = mock<GithubPublicApiUsageRepository>()
    private val githubFetchControlRepository = mock<GithubFetchControlRepository>()
    private val githubFetchPermitRepository = mock<GithubFetchPermitRepository>()
    private val githubEntityRefreshRepository = mock<GithubEntityRefreshRepository>()
    private val memberRepository = mock<MemberRepository>()
    private val integerIdService = mock<IntegerIdService>()

    @Test
    fun `회원 사용량 예약은 잠금 조회 후 최신 상태를 다시 읽는다`() {
        val usage = GithubApiUsage(id = 1L, memberId = MEMBER_ID, countStartAt = NOW)
        given(memberRepository.findForUpdateById(MEMBER_ID)).willReturn(mock<Member>())
        given(githubApiUsageRepository.findByMemberIdForUpdate(MEMBER_ID)).willReturn(usage)
        val service = apiUsageService()

        service.reserve(MEMBER_ID)

        verify(githubEntityRefreshRepository).refreshForUpdate(usage)
    }

    @Test
    fun `회원 사용량 정리는 잠금 조회 후 최신 상태를 다시 읽는다`() {
        val usage = GithubApiUsage(id = 1L, memberId = MEMBER_ID, countStartAt = NOW)
        usage.reserve(NOW)
        given(memberRepository.findForUpdateById(MEMBER_ID)).willReturn(mock<Member>())
        given(githubApiUsageRepository.findByMemberIdForUpdate(MEMBER_ID)).willReturn(usage)
        val service = apiUsageService()

        service.settle(MEMBER_ID, consumed = true)

        verify(githubEntityRefreshRepository).refreshForUpdate(usage)
    }

    @Test
    fun `공용 사용량 예약과 정리는 잠금 조회 후 최신 상태를 다시 읽는다`() {
        val usage = GithubPublicApiUsage(id = GithubPublicApiUsage.SINGLETON_ID, countStartAt = NOW)
        given(githubPublicApiUsageRepository.findByIdForUpdate(GithubPublicApiUsage.SINGLETON_ID)).willReturn(usage)
        val service = publicApiUsageService()

        service.reserve()
        service.settle(consumed = true, remaining = null, resetEpochSeconds = null)

        verify(githubEntityRefreshRepository, times(2)).refreshForUpdate(usage)
    }

    @Test
    fun `스케줄러 상태는 잠금 조회 후 최신 상태를 다시 읽는다`() {
        val control = GithubFetchControl(id = GithubFetchControl.SINGLETON_ID, nextAllowedAt = NOW)
        given(githubFetchControlRepository.findByIdForUpdate(GithubFetchControl.SINGLETON_ID)).willReturn(control)
        given(githubFetchPermitRepository.countByExpiresAtAfter(any())).willReturn(0)
        val state =
            GithubRequestSchedulerState(
                githubFetchControlRepository = githubFetchControlRepository,
                githubFetchPermitRepository = githubFetchPermitRepository,
                githubEntityRefreshRepository = githubEntityRefreshRepository,
            )

        state.tryAcquire(PERMIT_ID)

        verify(githubEntityRefreshRepository).refreshForUpdate(control)
    }

    private fun apiUsageService() =
        GithubApiUsageService(
            githubApiUsageRepository = githubApiUsageRepository,
            githubEntityRefreshRepository = githubEntityRefreshRepository,
            memberRepository = memberRepository,
            integerIdService = integerIdService,
        )

    private fun publicApiUsageService() =
        GithubPublicApiUsageService(
            githubPublicApiUsageRepository = githubPublicApiUsageRepository,
            githubEntityRefreshRepository = githubEntityRefreshRepository,
        )

    companion object {
        private const val MEMBER_ID = 10L
        private const val PERMIT_ID = 20L
        private val NOW = Instant.parse("2026-01-01T00:00:00Z")
    }
}
