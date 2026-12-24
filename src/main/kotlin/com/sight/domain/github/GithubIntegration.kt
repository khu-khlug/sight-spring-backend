package com.sight.domain.github

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "github_integration")
class GithubIntegration(
    @Id
    val memberId: Long,
    githubUserId: Long,
    credentials: String,
) {
    @Column(unique = true)
    var githubUserId: Long? = githubUserId
        private set

    @Column(columnDefinition = "TEXT")
    var credentials: String? = credentials
        private set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var status: GithubIntegrationStatus = GithubIntegrationStatus.CONNECTED
        private set

    var revokeAfter: Instant? = null
        private set

    fun beginRevocation(at: Instant) {
        check(status == GithubIntegrationStatus.CONNECTED)
        status = GithubIntegrationStatus.REVOKING
        revokeAfter = at
    }

    fun retryRevocation(at: Instant) {
        check(status == GithubIntegrationStatus.REVOKING)
        revokeAfter = at
    }

    fun replaceCredentials(value: String) {
        check(status != GithubIntegrationStatus.MANUAL)
        credentials = value
    }

    fun requireManualRevocation() {
        status = GithubIntegrationStatus.MANUAL
        githubUserId = null
        credentials = null
        revokeAfter = null
    }
}

enum class GithubIntegrationStatus {
    CONNECTED,
    REVOKING,
    MANUAL,
}
