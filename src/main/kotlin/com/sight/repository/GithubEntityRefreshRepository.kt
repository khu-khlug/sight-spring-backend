package com.sight.repository

import com.sight.domain.github.GithubApiUsage
import com.sight.domain.github.GithubCache
import com.sight.domain.github.GithubFetchControl
import com.sight.domain.github.GithubPublicApiUsage
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.springframework.stereotype.Repository

@Repository
class GithubEntityRefreshRepository(
    private val entityManager: EntityManager,
) {
    fun refreshForUpdate(usage: GithubApiUsage) {
        entityManager.refresh(usage, LockModeType.PESSIMISTIC_WRITE)
    }

    fun refreshForUpdate(usage: GithubPublicApiUsage) {
        entityManager.refresh(usage, LockModeType.PESSIMISTIC_WRITE)
    }

    fun refreshForUpdate(control: GithubFetchControl) {
        entityManager.refresh(control, LockModeType.PESSIMISTIC_WRITE)
    }

    fun refreshForUpdate(cache: GithubCache) {
        entityManager.refresh(cache, LockModeType.PESSIMISTIC_WRITE)
    }
}
