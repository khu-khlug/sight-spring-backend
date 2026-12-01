package com.sight.domain.github

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

@Entity
@Table(name = "github_public_api_usage")
class GithubPublicApiUsage(
    id: Long,
    countStartAt: Instant,
) {
    @Id
    @Column(name = "id", nullable = false)
    val id: Long = id

    @Column(name = "count_start_at", nullable = false)
    var countStartAt: Instant = countStartAt
        private set

    @Column(name = "used_count", nullable = false)
    var usedCount: Int = 0
        private set

    @Column(name = "pending_count", nullable = false)
    var pendingCount: Int = 0
        private set

    @Column(name = "reset_at")
    var resetAt: Instant? = null
        private set

    fun reserve(at: Instant) {
        val reset = resetAt
        if (reset != null && !at.isBefore(reset) && pendingCount == 0) {
            countStartAt = at
            usedCount = 0
            resetAt = null
        } else if (reset == null && !at.isBefore(countStartAt.plus(Duration.ofHours(1))) && pendingCount == 0) {
            countStartAt = at
            usedCount = 0
        }
        require(usedCount + pendingCount < HOURLY_LIMIT) { "GitHub 공용 호출 한도가 소진되었습니다." }
        pendingCount += 1
    }

    fun settle(consumed: Boolean) {
        require(pendingCount > 0) { "처리할 GitHub 공용 호출 예약이 없습니다." }
        pendingCount -= 1
        if (consumed) usedCount += 1
    }

    fun applyObservedRemaining(
        remaining: Long,
        resetEpochSeconds: Long?,
    ) {
        require(remaining in 0..HOURLY_LIMIT.toLong()) { "GitHub 공용 잔여량이 올바르지 않습니다." }
        val observedReset = resetEpochSeconds?.let(Instant::ofEpochSecond)
        val currentReset = resetAt
        if (observedReset != null && currentReset != null && observedReset.isBefore(currentReset)) return
        if (observedReset != null && currentReset != null && observedReset.isAfter(currentReset)) {
            countStartAt = Instant.now()
            usedCount = 0
        }
        usedCount = maxOf(usedCount, HOURLY_LIMIT - remaining.toInt())
        if (observedReset != null) resetAt = observedReset
    }

    companion object {
        const val SINGLETON_ID: Long = 1
        const val HOURLY_LIMIT: Int = 5000
    }
}
