package com.sight.service

import com.sight.core.exception.InternalServerErrorException
import com.sight.core.exception.NotFoundException
import com.sight.core.exception.TooManyRequestsException
import com.sight.domain.github.GithubApiUsage
import com.sight.repository.GithubApiUsageRepository
import com.sight.repository.GithubEntityRefreshRepository
import com.sight.repository.MemberRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GithubApiUsageService(
    private val githubApiUsageRepository: GithubApiUsageRepository,
    private val githubEntityRefreshRepository: GithubEntityRefreshRepository,
    private val memberRepository: MemberRepository,
    private val integerIdService: IntegerIdService,
) {
    @Transactional
    fun reserve(memberId: Long) {
        memberRepository.findForUpdateById(memberId) ?: throw NotFoundException("회원을 찾을 수 없습니다.")
        val now = Instant.now()
        val usage = githubApiUsageRepository.findByMemberIdForUpdate(memberId)
        if (usage == null) {
            githubApiUsageRepository.save(
                GithubApiUsage.createWithReservation(
                    id = integerIdService.nextId(),
                    memberId = memberId,
                    at = now,
                ),
            )
            return
        }
        githubEntityRefreshRepository.refreshForUpdate(usage)
        try {
            usage.reserve(now)
        } catch (exception: IllegalArgumentException) {
            throw TooManyRequestsException("GitHub API 시간당 호출 한도를 초과했습니다.")
        }
    }

    @Transactional
    fun settle(
        memberId: Long,
        consumed: Boolean,
    ) {
        memberRepository.findForUpdateById(memberId) ?: throw NotFoundException("회원을 찾을 수 없습니다.")
        val usage =
            githubApiUsageRepository.findByMemberIdForUpdate(memberId)
                ?: throw InternalServerErrorException("GitHub API 호출량 예약을 찾을 수 없습니다.")
        githubEntityRefreshRepository.refreshForUpdate(usage)
        if (consumed) {
            usage.confirmUsage()
        } else {
            usage.releaseReservation()
        }
    }

    @Transactional
    fun resetPendingReservations() {
        githubApiUsageRepository.resetPendingCount()
    }
}
