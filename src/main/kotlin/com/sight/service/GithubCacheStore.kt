package com.sight.service

import com.sight.core.exception.InternalServerErrorException
import com.sight.domain.github.GithubCache
import com.sight.domain.github.GithubCacheType
import com.sight.repository.GithubCacheRepository
import com.sight.repository.GithubEntityRefreshRepository
import com.sight.repository.GithubFetchControlRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GithubCacheStore(
    private val githubCacheRepository: GithubCacheRepository,
    private val githubFetchControlRepository: GithubFetchControlRepository,
    private val githubEntityRefreshRepository: GithubEntityRefreshRepository,
) {
    @Transactional
    fun store(
        id: String,
        type: GithubCacheType,
        requestUrl: String,
        content: String,
        etag: String?,
        expectedCachedAt: Instant? = null,
    ): GithubCacheStoreResult {
        val now = Instant.now()
        githubFetchControlRepository.insertSingletonIfMissing(now)
        githubFetchControlRepository.findByIdForUpdate(1)
            ?: throw InternalServerErrorException("GitHub 캐시 저장 잠금을 얻을 수 없습니다.")
        val existing = githubCacheRepository.findByIdForUpdate(id)?.also(githubEntityRefreshRepository::refreshForUpdate)
        if (existing != null) {
            if (expectedCachedAt != null && existing.cachedAt != expectedCachedAt) {
                return GithubCacheStoreResult.changed(existing.toSnapshot())
            }
            existing.replaceContent(content, now, etag)
            return GithubCacheStoreResult.stored()
        }
        if (expectedCachedAt != null) {
            return GithubCacheStoreResult.changed(null)
        }

        val caches = githubCacheRepository.findAllForUpdate()
        if (caches.size >= GithubCache.MAX_ENTRIES) {
            githubCacheRepository.delete(caches.first())
        }
        githubCacheRepository.save(
            GithubCache(
                id = id,
                type = type,
                requestUrl = requestUrl,
                content = content,
                cachedAt = now,
                etag = etag,
            ),
        )
        return GithubCacheStoreResult.stored()
    }

    @Transactional
    fun confirmUnchanged(
        id: String,
        expectedCachedAt: Instant? = null,
    ): GithubCacheStoreResult {
        val now = Instant.now()
        githubFetchControlRepository.insertSingletonIfMissing(now)
        githubFetchControlRepository.findByIdForUpdate(1)
            ?: throw InternalServerErrorException("GitHub 캐시 저장 잠금을 얻을 수 없습니다.")
        val cache = githubCacheRepository.findByIdForUpdate(id)?.also(githubEntityRefreshRepository::refreshForUpdate)
        if (cache == null) {
            if (expectedCachedAt != null) return GithubCacheStoreResult.changed(null)
            throw InternalServerErrorException("GitHub 캐시를 확인할 수 없습니다.")
        }
        if (expectedCachedAt != null && cache.cachedAt != expectedCachedAt) {
            return GithubCacheStoreResult.changed(cache.toSnapshot())
        }
        cache.confirmUnchanged(now)
        return GithubCacheStoreResult.stored()
    }

    @Transactional
    fun supplement(
        id: String,
        content: String,
        expectedCachedAt: Instant? = null,
    ): GithubCacheStoreResult {
        val now = Instant.now()
        githubFetchControlRepository.insertSingletonIfMissing(now)
        githubFetchControlRepository.findByIdForUpdate(1)
            ?: throw InternalServerErrorException("GitHub 캐시 저장 잠금을 얻을 수 없습니다.")
        val cache = githubCacheRepository.findByIdForUpdate(id)?.also(githubEntityRefreshRepository::refreshForUpdate)
        if (cache == null) {
            if (expectedCachedAt != null) return GithubCacheStoreResult.changed(null)
            throw InternalServerErrorException("GitHub 캐시를 확인할 수 없습니다.")
        }
        if (expectedCachedAt != null && cache.cachedAt != expectedCachedAt) {
            return GithubCacheStoreResult.changed(cache.toSnapshot())
        }
        cache.supplementContent(content, now)
        return GithubCacheStoreResult.stored()
    }

    private fun GithubCache.toSnapshot(): GithubCacheSnapshot =
        GithubCacheSnapshot(
            content = content,
            etag = etag,
            cachedAt = cachedAt,
        )
}

data class GithubCacheSnapshot(
    val content: String,
    val etag: String?,
    val cachedAt: Instant,
)

data class GithubCacheStoreResult(
    val stored: Boolean,
    val latest: GithubCacheSnapshot?,
) {
    companion object {
        fun stored(): GithubCacheStoreResult = GithubCacheStoreResult(stored = true, latest = null)

        fun changed(latest: GithubCacheSnapshot?): GithubCacheStoreResult = GithubCacheStoreResult(stored = false, latest = latest)
    }
}
