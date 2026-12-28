package com.sight.repository

import com.sight.domain.github.GithubApiUsage
import com.sight.domain.github.GithubCache
import com.sight.domain.github.GithubCacheType
import com.sight.domain.github.GithubFetchControl
import com.sight.domain.github.GithubPublicApiUsage
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import java.time.Instant

class GithubEntityRefreshRepositoryTest {
    private val entityManager = mock<EntityManager>()
    private val repository = GithubEntityRefreshRepository(entityManager)

    @Test
    fun `회원 호출량을 잠금과 함께 최신 상태로 다시 읽는다`() {
        val usage = GithubApiUsage(id = 1L, memberId = 2L, countStartAt = NOW)

        repository.refreshForUpdate(usage)

        verify(entityManager).refresh(usage, LockModeType.PESSIMISTIC_WRITE)
    }

    @Test
    fun `공용 호출량을 잠금과 함께 최신 상태로 다시 읽는다`() {
        val usage = GithubPublicApiUsage(id = GithubPublicApiUsage.SINGLETON_ID, countStartAt = NOW)

        repository.refreshForUpdate(usage)

        verify(entityManager).refresh(usage, LockModeType.PESSIMISTIC_WRITE)
    }

    @Test
    fun `스케줄러 상태를 잠금과 함께 최신 상태로 다시 읽는다`() {
        val control = GithubFetchControl(id = GithubFetchControl.SINGLETON_ID, nextAllowedAt = NOW)

        repository.refreshForUpdate(control)

        verify(entityManager).refresh(control, LockModeType.PESSIMISTIC_WRITE)
    }

    @Test
    fun `캐시를 잠금과 함께 최신 상태로 다시 읽는다`() {
        val cache =
            GithubCache(
                id = "commits:sight/demo:main",
                type = GithubCacheType.COMMITS,
                requestUrl = "https://api.github.com/repos/sight/demo/commits",
                content = "[]",
                cachedAt = NOW,
            )

        repository.refreshForUpdate(cache)

        verify(entityManager).refresh(cache, LockModeType.PESSIMISTIC_WRITE)
    }

    companion object {
        private val NOW = Instant.parse("2026-01-01T00:00:00Z")
    }
}
