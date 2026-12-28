package com.sight.service

import com.sight.core.exception.BadGatewayException
import com.sight.domain.github.GithubPublicApiUsage
import com.sight.repository.GithubEntityRefreshRepository
import com.sight.repository.GithubPublicApiUsageRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GithubPublicApiUsageService(
    private val githubPublicApiUsageRepository: GithubPublicApiUsageRepository,
    private val githubEntityRefreshRepository: GithubEntityRefreshRepository,
) {
    @Transactional
    fun reserve() {
        val now = Instant.now()
        githubPublicApiUsageRepository.insertSingletonIfMissing(now)
        val usage =
            githubPublicApiUsageRepository.findByIdForUpdate(GithubPublicApiUsage.SINGLETON_ID)
                ?: throw BadGatewayException("GitHub 공용 호출량을 확인할 수 없습니다.")
        githubEntityRefreshRepository.refreshForUpdate(usage)
        try {
            usage.reserve(now)
        } catch (exception: IllegalArgumentException) {
            throw BadGatewayException("GitHub 공용 호출 한도가 소진되었습니다.")
        }
    }

    @Transactional
    fun settle(
        consumed: Boolean,
        remaining: Long?,
        resetEpochSeconds: Long?,
    ) {
        val usage =
            githubPublicApiUsageRepository.findByIdForUpdate(GithubPublicApiUsage.SINGLETON_ID)
                ?: throw BadGatewayException("GitHub 공용 호출량을 확인할 수 없습니다.")
        githubEntityRefreshRepository.refreshForUpdate(usage)
        if (remaining != null) {
            usage.applyObservedRemaining(remaining, resetEpochSeconds)
            usage.settle(consumed = false)
        } else {
            usage.settle(consumed)
        }
    }

    @Transactional
    fun resetPendingReservations() {
        githubPublicApiUsageRepository.resetPendingCount()
    }
}
