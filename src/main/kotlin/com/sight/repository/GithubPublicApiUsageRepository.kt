package com.sight.repository

import com.sight.domain.github.GithubPublicApiUsage
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface GithubPublicApiUsageRepository : JpaRepository<GithubPublicApiUsage, Long> {
    @Modifying
    @Query(
        value =
            "INSERT IGNORE INTO github_public_api_usage (id, count_start_at, used_count, pending_count) " +
                "VALUES (1, :now, 0, 0)",
        nativeQuery = true,
    )
    fun insertSingletonIfMissing(
        @Param("now") now: Instant,
    ): Int

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select usage from GithubPublicApiUsage usage where usage.id = :id")
    fun findByIdForUpdate(
        @Param("id") id: Long,
    ): GithubPublicApiUsage?

    @Modifying
    @Query("UPDATE GithubPublicApiUsage usage SET usage.pendingCount = 0")
    fun resetPendingCount(): Int
}
