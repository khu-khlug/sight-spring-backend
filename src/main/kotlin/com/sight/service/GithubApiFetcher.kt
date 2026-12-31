package com.sight.service

import com.sight.core.exception.BadGatewayException
import org.springframework.stereotype.Service
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException

@Service
class GithubApiFetcher(
    private val githubApiClient: GithubApiClient,
    private val githubApiUsageService: GithubApiUsageService,
    private val githubPublicApiUsageService: GithubPublicApiUsageService,
    private val githubRefreshLimitService: GithubRefreshLimitService,
    private val githubRequestScheduler: GithubRequestScheduler,
    private val userGithubIntegrationService: UserGithubIntegrationService,
) {
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<GithubApiResponse>>()

    fun get(
        memberId: Long,
        url: String,
        etag: String?,
    ): GithubApiResponse {
        val key = "$url\n${etag.orEmpty()}"
        val result = CompletableFuture<GithubApiResponse>()
        val existing = inFlight.putIfAbsent(key, result)
        if (existing != null) {
            return try {
                existing.get()
            } catch (exception: InterruptedException) {
                Thread.currentThread().interrupt()
                throw BadGatewayException("GitHub 저장소 조회가 중단되었습니다.")
            } catch (exception: ExecutionException) {
                throw exception.cause ?: exception
            }
        }

        try {
            val response = fetch(memberId, url, etag)
            result.complete(response)
            return response
        } catch (exception: RuntimeException) {
            result.completeExceptionally(exception)
            throw exception
        } finally {
            inFlight.remove(key, result)
        }
    }

    fun checkRefreshLimit(repositoryKey: String) {
        githubRefreshLimitService.check(repositoryKey)
    }

    fun usesPersonalGithubUsage(memberId: Long): Boolean = userGithubIntegrationService.usesPersonalGithubUsage(memberId)

    fun getPersonal(
        memberId: Long,
        url: String,
    ): GithubApiResponse {
        var rejectedToken: String? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            val permitId = githubRequestScheduler.acquire()
            val response =
                try {
                    val token = userGithubIntegrationService.getPersonalGithubToken(memberId, rejectedToken)
                    githubApiClient.get(url, null, token).also {
                        if (it.statusCode == 401 && rejectedToken == null && attempt < MAX_ATTEMPTS - 1) {
                            rejectedToken = token
                        } else if (!isRateLimited(it) || attempt == MAX_ATTEMPTS - 1) {
                            return it
                        }
                    }
                } finally {
                    githubRequestScheduler.release(permitId)
                }
            if (isRateLimited(response)) waitForRetry(response)
        }
        throw BadGatewayException("GitHub 저장소 조회에 실패했습니다.")
    }

    private fun fetch(
        memberId: Long,
        url: String,
        etag: String?,
    ): GithubApiResponse {
        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            val permitId = githubRequestScheduler.acquire()
            try {
                githubApiUsageService.reserve(memberId)
            } catch (exception: RuntimeException) {
                runIndependently(
                    exception,
                    { githubRequestScheduler.release(permitId) },
                )
            }
            try {
                githubPublicApiUsageService.reserve()
            } catch (exception: RuntimeException) {
                runIndependently(
                    exception,
                    { githubApiUsageService.settle(memberId, consumed = false) },
                    { githubRequestScheduler.release(permitId) },
                )
            }
            val response =
                try {
                    githubApiClient.get(url, etag)
                } catch (exception: RuntimeException) {
                    runIndependently(
                        exception,
                        { githubRequestScheduler.release(permitId) },
                        { githubApiUsageService.settle(memberId, consumed = false) },
                        {
                            githubPublicApiUsageService.settle(
                                consumed = false,
                                remaining = null,
                                resetEpochSeconds = null,
                            )
                        },
                    )
                }

            val consumed =
                response.statusCode != 304 &&
                    response.statusCode != 429 &&
                    !(
                        response.statusCode == 403 &&
                            (response.retryAfterSeconds != null || response.rateLimitRemaining == 0L)
                    )
            runIndependently(
                { githubRequestScheduler.release(permitId) },
                { githubApiUsageService.settle(memberId, consumed) },
                {
                    githubPublicApiUsageService.settle(
                        consumed,
                        response.rateLimitRemaining,
                        response.rateLimitResetEpochSeconds,
                    )
                },
            )
            if (!isRateLimited(response) || attempt == MAX_ATTEMPTS - 1) return response

            waitForRetry(response)
            attempt += 1
        }
        throw BadGatewayException("GitHub 저장소 조회에 실패했습니다.")
    }

    private fun runIndependently(vararg actions: () -> Unit) {
        executeIndependently(actions)?.let { throw it }
    }

    private fun runIndependently(
        primaryException: RuntimeException,
        vararg actions: () -> Unit,
    ): Nothing {
        executeIndependently(actions)?.let(primaryException::addSuppressed)
        throw primaryException
    }

    private fun executeIndependently(actions: Array<out () -> Unit>): RuntimeException? {
        var failure: RuntimeException? = null
        actions.forEach { action ->
            try {
                action()
            } catch (exception: RuntimeException) {
                if (failure == null) {
                    failure = exception
                } else {
                    failure?.addSuppressed(exception)
                }
            }
        }
        return failure
    }

    private fun isRateLimited(response: GithubApiResponse): Boolean =
        response.statusCode == 429 ||
            (
                response.statusCode == 403 &&
                    response.rateLimitRemaining != 0L &&
                    response.retryAfterSeconds != null
            )

    private fun waitForRetry(response: GithubApiResponse) {
        val waitMillis =
            response.retryAfterSeconds?.times(1000)
                ?: response.rateLimitResetEpochSeconds
                    ?.let { (it - Instant.now().epochSecond).coerceAtLeast(1) * 1000 }
                ?: if (response.statusCode == 429) DEFAULT_RETRY_WAIT_MILLIS else return
        try {
            Thread.sleep(waitMillis.coerceAtLeast(1))
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            throw BadGatewayException("GitHub 저장소 조회가 중단되었습니다.")
        }
    }

    companion object {
        private const val MAX_ATTEMPTS = 3
        private const val DEFAULT_RETRY_WAIT_MILLIS = 1000L
    }
}
