package com.sight.repository

import com.sight.domain.github.GithubRefreshLimit
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface GithubRefreshLimitRepository : JpaRepository<GithubRefreshLimit, String> {
    @Modifying
    @Query(
        value =
            "INSERT IGNORE INTO github_refresh_limit (id, window_started_at, request_count) " +
                "VALUES (:id, :now, 0)",
        nativeQuery = true,
    )
    fun insertIfMissing(
        @Param("id") id: String,
        @Param("now") now: Instant,
    ): Int

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select limitRow from GithubRefreshLimit limitRow where limitRow.id = :id")
    fun findByIdForUpdate(
        @Param("id") id: String,
    ): GithubRefreshLimit?
}
