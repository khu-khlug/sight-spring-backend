package com.sight.service

import com.sight.core.exception.BadGatewayException
import com.sight.domain.github.GithubFetchControl
import com.sight.domain.github.GithubFetchPermit
import com.sight.repository.GithubEntityRefreshRepository
import com.sight.repository.GithubFetchControlRepository
import com.sight.repository.GithubFetchPermitRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant

@Service
class GithubRequestScheduler(
    private val githubRequestSchedulerState: GithubRequestSchedulerState,
    private val integerIdService: IntegerIdService,
) {
    fun acquire(): Long {
        val permitId = integerIdService.nextId()
        while (true) {
            val waitMillis = githubRequestSchedulerState.tryAcquire(permitId)
            if (waitMillis == 0L) return permitId
            try {
                Thread.sleep(waitMillis)
            } catch (exception: InterruptedException) {
                Thread.currentThread().interrupt()
                throw BadGatewayException("GitHub 저장소 조회가 중단되었습니다.")
            }
        }
    }

    fun release(permitId: Long) {
        githubRequestSchedulerState.release(permitId)
    }
}

@Service
class GithubRequestSchedulerState(
    private val githubFetchControlRepository: GithubFetchControlRepository,
    private val githubFetchPermitRepository: GithubFetchPermitRepository,
    private val githubEntityRefreshRepository: GithubEntityRefreshRepository,
) {
    @Transactional
    fun tryAcquire(permitId: Long): Long {
        val now = Instant.now()
        githubFetchControlRepository.insertSingletonIfMissing(now)
        val control =
            githubFetchControlRepository.findByIdForUpdate(GithubFetchControl.SINGLETON_ID)
                ?: throw IllegalStateException("GitHub 요청 제한 상태를 찾을 수 없습니다.")
        githubEntityRefreshRepository.refreshForUpdate(control)
        githubFetchPermitRepository.deleteExpired(now)

        if (githubFetchPermitRepository.countByExpiresAtAfter(now) >= MAX_CONCURRENT_REQUESTS) {
            return CONCURRENCY_POLL_MILLIS
        }
        if (now.isBefore(control.nextAllowedAt)) {
            return Duration.between(now, control.nextAllowedAt).toMillis().coerceAtLeast(1)
        }

        githubFetchPermitRepository.save(
            GithubFetchPermit(
                id = permitId,
                expiresAt = now.plusSeconds(PERMIT_LEASE_SECONDS),
            ),
        )
        control.scheduleNext(now.plusMillis(MINIMUM_REQUEST_INTERVAL_MILLIS))
        return 0
    }

    @Transactional
    fun release(permitId: Long) {
        githubFetchPermitRepository.deleteById(permitId)
    }

    companion object {
        private const val MAX_CONCURRENT_REQUESTS = 10
        private const val MINIMUM_REQUEST_INTERVAL_MILLIS = 200L
        private const val CONCURRENCY_POLL_MILLIS = 25L
        private const val PERMIT_LEASE_SECONDS = 30L
    }
}
