package com.sight.domain.github

import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GithubRequestLimitsTest {
    @Test
    fun `회원 한도는 예약 중인 요청도 포함한다`() {
        val now = Instant.parse("2026-01-01T00:00:00Z")
        val usage = GithubApiUsage(id = 1, memberId = 2, countStartAt = now)

        repeat(GithubApiUsage.HOURLY_LIMIT) { usage.reserve(now) }

        assertFailsWith<IllegalArgumentException> { usage.reserve(now) }
        usage.confirmUsage()
        assertEquals(0, usage.remainingCount)
    }

    @Test
    fun `공용 잔여량 헤더는 예약 호출을 중복 차감하지 않는다`() {
        val now = Instant.parse("2026-01-01T00:00:00Z")
        val usage = GithubPublicApiUsage(id = GithubPublicApiUsage.SINGLETON_ID, countStartAt = now)

        usage.reserve(now)
        usage.applyObservedRemaining(remaining = 4999, resetEpochSeconds = now.plusSeconds(3600).epochSecond)
        usage.settle(consumed = false)

        assertEquals(1, usage.usedCount)
        assertEquals(0, usage.pendingCount)
    }

    @Test
    fun `공용 한도는 시간당 5000회로 제한한다`() {
        val now = Instant.parse("2026-01-01T00:00:00Z")
        val usage = GithubPublicApiUsage(id = GithubPublicApiUsage.SINGLETON_ID, countStartAt = now)

        repeat(GithubPublicApiUsage.HOURLY_LIMIT) {
            usage.reserve(now)
            usage.settle(consumed = true)
        }

        assertFailsWith<IllegalArgumentException> { usage.reserve(now) }
    }

    @Test
    fun `저장소별 새로고침은 분당 10회까지 허용한다`() {
        val now = Instant.parse("2026-01-01T00:00:00Z")
        val limit = GithubRefreshLimit(id = "repo-key", windowStartedAt = now)

        repeat(GithubRefreshLimit.REQUEST_LIMIT) { limit.reserve(now) }

        assertFailsWith<IllegalArgumentException> { limit.reserve(now) }
    }
}
