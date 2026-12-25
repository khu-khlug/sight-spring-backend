package com.sight.repository

import com.sight.domain.github.GithubFetchControl
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface GithubFetchControlRepository : JpaRepository<GithubFetchControl, Long> {
    @Modifying
    @Query(
        value = "INSERT IGNORE INTO github_fetch_control (id, next_allowed_at) VALUES (1, :now)",
        nativeQuery = true,
    )
    fun insertSingletonIfMissing(
        @Param("now") now: Instant,
    ): Int

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select control from GithubFetchControl control where control.id = :id")
    fun findByIdForUpdate(
        @Param("id") id: Long,
    ): GithubFetchControl?
}
