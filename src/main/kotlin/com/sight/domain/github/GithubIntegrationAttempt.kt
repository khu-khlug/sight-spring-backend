package com.sight.domain.github

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "github_integration_attempt", indexes = [Index(name = "idx_github_integration_attempt_expires", columnList = "expires_at")])
class GithubIntegrationAttempt(
    @Id
    val memberId: Long,
    state: String,
    verifier: String,
    expiresAt: Instant,
) {
    @Column(nullable = false, length = 64)
    var state: String = state
        private set

    @Column(nullable = false, length = 255)
    var verifier: String = verifier
        private set

    @Column(nullable = false)
    var expiresAt: Instant = expiresAt
        private set

    @Column(nullable = false)
    var consumed: Boolean = false
        private set

    fun replace(
        state: String,
        verifier: String,
        expiresAt: Instant,
    ) {
        this.state = state
        this.verifier = verifier
        this.expiresAt = expiresAt
        consumed = false
    }

    fun consume(
        state: String,
        now: Instant,
    ): String? {
        if (this.state != state || consumed || !now.isBefore(expiresAt)) return null
        consumed = true
        return verifier
    }
}
