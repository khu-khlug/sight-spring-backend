package com.sight.repository

import com.sight.domain.github.GithubFetchPermit
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface GithubFetchPermitRepository : JpaRepository<GithubFetchPermit, Long> {
    fun countByExpiresAtAfter(at: Instant): Long

    @Modifying
    @Query("delete from GithubFetchPermit permit where permit.expiresAt <= :at")
    fun deleteExpired(
        @Param("at") at: Instant,
    ): Int
}
