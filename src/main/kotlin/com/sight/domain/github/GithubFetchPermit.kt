package com.sight.domain.github

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "github_fetch_permit")
class GithubFetchPermit(
    id: Long,
    expiresAt: Instant,
) {
    @Id
    @Column(name = "id", nullable = false)
    val id: Long = id

    @Column(name = "expires_at", nullable = false)
    val expiresAt: Instant = expiresAt
}
