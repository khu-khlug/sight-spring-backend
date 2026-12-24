package com.sight.repository

import com.sight.domain.github.GithubIntegrationAttempt
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface GithubIntegrationAttemptRepository : JpaRepository<GithubIntegrationAttempt, Long> {
    @Modifying
    @Query("delete from GithubIntegrationAttempt a where a.expiresAt <= :now")
    fun deleteExpired(now: Instant): Int
}
