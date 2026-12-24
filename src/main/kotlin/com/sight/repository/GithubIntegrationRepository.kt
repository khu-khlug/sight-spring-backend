package com.sight.repository

import com.sight.domain.github.GithubIntegration
import com.sight.domain.github.GithubIntegrationStatus
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface GithubIntegrationRepository : JpaRepository<GithubIntegration, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findByMemberId(memberId: Long): GithubIntegration?

    fun existsByMemberIdAndStatus(
        memberId: Long,
        status: GithubIntegrationStatus,
    ): Boolean

    fun existsByGithubUserId(githubUserId: Long): Boolean

    @Query("select g.memberId from GithubIntegration g where g.revokeAfter <= :now order by g.revokeAfter, g.memberId")
    fun listDueRevocationMemberIds(
        now: Instant,
        pageable: Pageable,
    ): List<Long>
}
