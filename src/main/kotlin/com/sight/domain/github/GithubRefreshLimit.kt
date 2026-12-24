package com.sight.domain.github

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

@Entity
@Table(name = "github_refresh_limit")
class GithubRefreshLimit(
    id: String,
    windowStartedAt: Instant,
) {
    @Id
    @Column(name = "id", nullable = false, length = 64)
    val id: String = id

    @Column(name = "window_started_at", nullable = false)
    var windowStartedAt: Instant = windowStartedAt
        private set

    @Column(name = "request_count", nullable = false)
    var requestCount: Int = 0
        private set

    fun reserve(at: Instant) {
        if (!at.isBefore(windowStartedAt.plus(WINDOW))) {
            windowStartedAt = at
            requestCount = 0
        }
        require(requestCount < REQUEST_LIMIT) { "같은 저장소는 1분에 10회까지만 새로고침할 수 있습니다." }
        requestCount += 1
    }

    companion object {
        private val WINDOW: Duration = Duration.ofMinutes(1)
        const val REQUEST_LIMIT: Int = 10
    }
}
