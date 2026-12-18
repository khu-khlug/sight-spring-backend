package com.sight.service

import com.sight.core.exception.InternalServerErrorException
import com.sight.domain.github.GithubCache
import com.sight.domain.github.GithubCacheType
import com.sight.repository.GithubCacheRepository
import com.sight.repository.GithubFetchControlRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GithubCacheStore(
    private val githubCacheRepository: GithubCacheRepository,
    private val githubFetchControlRepository: GithubFetchControlRepository,
) {
    @Transactional
    fun store(
        id: String,
        type: GithubCacheType,
        requestUrl: String,
        content: String,
        etag: String?,
    ) {
        val now = Instant.now()
        githubFetchControlRepository.insertSingletonIfMissing(now)
        githubFetchControlRepository.findByIdForUpdate(1)
            ?: throw InternalServerErrorException("GitHub 캐시 저장 잠금을 얻을 수 없습니다.")
        val existing = githubCacheRepository.findByIdForUpdate(id)
        if (existing != null) {
            existing.replaceContent(content, now, etag)
            return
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
    }

    @Transactional
    fun confirmUnchanged(id: String) {
        val now = Instant.now()
        githubFetchControlRepository.insertSingletonIfMissing(now)
        githubFetchControlRepository.findByIdForUpdate(1)
            ?: throw InternalServerErrorException("GitHub 캐시 저장 잠금을 얻을 수 없습니다.")
        val cache =
            githubCacheRepository.findByIdForUpdate(id)
                ?: throw InternalServerErrorException("GitHub 캐시를 확인할 수 없습니다.")
        cache.confirmUnchanged(now)
    }

    @Transactional
    fun supplement(
        id: String,
        content: String,
    ) {
        val now = Instant.now()
        githubFetchControlRepository.insertSingletonIfMissing(now)
        githubFetchControlRepository.findByIdForUpdate(1)
            ?: throw InternalServerErrorException("GitHub 캐시 저장 잠금을 얻을 수 없습니다.")
        val cache =
            githubCacheRepository.findByIdForUpdate(id)
                ?: throw InternalServerErrorException("GitHub 캐시를 확인할 수 없습니다.")
        cache.supplementContent(content, now)
    }
}
