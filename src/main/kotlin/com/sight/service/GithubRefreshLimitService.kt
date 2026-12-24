package com.sight.service

import com.sight.core.exception.TooManyRequestsException
import com.sight.repository.GithubRefreshLimitRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant

@Service
class GithubRefreshLimitService(
    private val githubRefreshLimitRepository: GithubRefreshLimitRepository,
) {
    @Transactional
    fun check(repositoryKey: String) {
        val id = cacheKey(repositoryKey)
        val now = Instant.now()
        githubRefreshLimitRepository.insertIfMissing(id, now)
        val limit =
            githubRefreshLimitRepository.findByIdForUpdate(id)
                ?: throw IllegalStateException("저장소 새로고침 제한 상태를 찾을 수 없습니다.")
        try {
            limit.reserve(now)
        } catch (exception: IllegalArgumentException) {
            throw TooManyRequestsException("같은 저장소는 1분에 10회까지만 새로고침할 수 있습니다.")
        }
    }

    private fun cacheKey(repositoryKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(repositoryKey.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
