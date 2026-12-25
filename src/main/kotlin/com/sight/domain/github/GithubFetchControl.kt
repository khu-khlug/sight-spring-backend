package com.sight.domain.github

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "github_fetch_control")
class GithubFetchControl(
    id: Long,
    nextAllowedAt: Instant,
) {
    @Id
    @Column(name = "id", nullable = false)
    val id: Long = id

    @Column(name = "next_allowed_at", nullable = false)
    var nextAllowedAt: Instant = nextAllowedAt
        private set

    fun scheduleNext(at: Instant) {
        nextAllowedAt = at
    }

    companion object {
        const val SINGLETON_ID: Long = 1
    }
}
