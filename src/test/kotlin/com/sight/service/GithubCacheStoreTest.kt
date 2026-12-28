package com.sight.service

import com.sight.domain.github.GithubCache
import com.sight.domain.github.GithubCacheType
import com.sight.domain.github.GithubFetchControl
import com.sight.repository.GithubCacheRepository
import com.sight.repository.GithubEntityRefreshRepository
import com.sight.repository.GithubFetchControlRepository
import org.junit.jupiter.api.Test
import org.mockito.kotlin.given
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class GithubCacheStoreTest {
    private val githubCacheRepository = mock<GithubCacheRepository>()
    private val githubFetchControlRepository = mock<GithubFetchControlRepository>()
    private val githubEntityRefreshRepository = mock<GithubEntityRefreshRepository>()
    private val store =
        GithubCacheStore(
            githubCacheRepository = githubCacheRepository,
            githubFetchControlRepository = githubFetchControlRepository,
            githubEntityRefreshRepository = githubEntityRefreshRepository,
        )

    @Test
    fun `저장 직전 캐시가 바뀌면 이전 스냅샷으로 덮어쓰지 않는다`() {
        val cachedAt = Instant.parse("2026-01-01T00:00:00Z")
        val cache = cache(cachedAt)
        given(githubFetchControlRepository.findByIdForUpdate(GithubFetchControl.SINGLETON_ID))
            .willReturn(GithubFetchControl(GithubFetchControl.SINGLETON_ID, cachedAt))
        given(githubCacheRepository.findByIdForUpdate(CACHE_ID)).willReturn(cache)

        val result =
            store.store(
                id = CACHE_ID,
                type = GithubCacheType.COMMITS,
                requestUrl = REQUEST_URL,
                content = "new",
                etag = "\"new-etag\"",
                expectedCachedAt = cachedAt.minusSeconds(1),
            )

        assertFalse(result.stored)
        assertEquals(cachedAt, result.latest?.cachedAt)
        assertEquals("old", cache.content)
        verify(githubEntityRefreshRepository).refreshForUpdate(cache)
    }

    @Test
    fun `304 확인 직전 캐시가 바뀌면 최신 스냅샷을 반환한다`() {
        val cachedAt = Instant.parse("2026-01-01T00:00:00Z")
        val cache = cache(cachedAt)
        given(githubFetchControlRepository.findByIdForUpdate(GithubFetchControl.SINGLETON_ID))
            .willReturn(GithubFetchControl(GithubFetchControl.SINGLETON_ID, cachedAt))
        given(githubCacheRepository.findByIdForUpdate(CACHE_ID)).willReturn(cache)

        val result = store.confirmUnchanged(CACHE_ID, cachedAt.minusSeconds(1))

        assertFalse(result.stored)
        assertEquals(cachedAt, result.latest?.cachedAt)
        assertEquals(cachedAt, cache.cachedAt)
        verify(githubEntityRefreshRepository).refreshForUpdate(cache)
    }

    private fun cache(cachedAt: Instant): GithubCache =
        GithubCache(
            id = CACHE_ID,
            type = GithubCacheType.COMMITS,
            requestUrl = REQUEST_URL,
            content = "old",
            cachedAt = cachedAt,
            etag = "\"old-etag\"",
        )

    companion object {
        private const val CACHE_ID = "commits:sight/demo:main"
        private const val REQUEST_URL = "https://api.github.com/repos/sight/demo/commits"
    }
}
