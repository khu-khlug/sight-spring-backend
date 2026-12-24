package com.sight.service

import com.fasterxml.jackson.databind.ObjectMapper
import com.sight.config.GithubOAuthSettings
import com.sight.core.exception.BadGatewayException
import com.sight.core.exception.BadRequestException
import com.sight.core.exception.ConflictException
import com.sight.core.exception.NotFoundException
import com.sight.domain.github.GithubIntegration
import com.sight.domain.github.GithubIntegrationAttempt
import com.sight.domain.github.GithubIntegrationStatus
import com.sight.repository.GithubIntegrationAttemptRepository
import com.sight.repository.GithubIntegrationRepository
import com.sight.repository.MemberPreferenceRepository
import com.sight.repository.MemberRepository
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.PageRequest
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64

@Service
class UserGithubIntegrationService(
    private val integrations: GithubIntegrationRepository,
    private val attempts: GithubIntegrationAttemptRepository,
    private val members: MemberRepository,
    private val preferences: MemberPreferenceRepository,
    private val oauth: GithubOAuthClient,
    private val settings: GithubOAuthSettings,
    private val objectMapper: ObjectMapper,
    transactionManager: PlatformTransactionManager,
) {
    // 반복 요청에서도 잠금 획득 후 DB의 최신 연동 상태를 읽는다.
    private val transaction =
        TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    @Transactional(readOnly = true)
    fun usesPersonalGithubUsage(memberId: Long): Boolean =
        preferences.findByMemberId(memberId)?.usePersonalGithubUsage == true &&
            integrations.existsByMemberIdAndStatus(memberId, GithubIntegrationStatus.CONNECTED)

    fun createGithubAuthorizationUrl(memberId: Long): String {
        val encryption = settings.encryptor ?: throw BadGatewayException("GitHub 계정 연동이 설정되지 않았습니다.")
        val state = randomString()
        val verifier = randomString()
        val challenge = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val encryptedVerifier = encryption.encrypt(verifier)
        transaction.executeWithoutResult {
            lockMember(memberId)
            requireCanConnect(integrations.findByMemberId(memberId))
            val expiresAt = Instant.now().plus(ATTEMPT_LIFETIME)
            val attempt = attempts.findById(memberId).orElse(null)
            if (attempt == null) {
                attempts.save(GithubIntegrationAttempt(memberId, state, encryptedVerifier, expiresAt))
            } else {
                attempt.replace(state, encryptedVerifier, expiresAt)
            }
        }
        return oauth.authorizationUrl(state, challenge)
    }

    fun completeGithubIntegration(
        memberId: Long,
        state: String,
        code: String?,
        denied: Boolean,
    ): GithubConnectionResult {
        val encryption = settings.encryptor ?: throw BadGatewayException("GitHub 계정 연동이 설정되지 않았습니다.")
        val encryptedVerifier =
            transaction.execute {
                lockMember(memberId)
                attempts.findById(memberId).orElse(null)?.consume(state, Instant.now())
            } ?: throw BadRequestException("유효하지 않은 GitHub 계정 연동 요청입니다.")

        return try {
            if (denied) return GithubConnectionResult.CANCELLED
            if (code.isNullOrBlank()) throw BadRequestException("GitHub 승인 코드가 필요합니다.")
            val tokens = oauth.exchange(code, encryption.decrypt(encryptedVerifier))
            val githubUserId = oauth.getUserId(tokens.accessToken)
            transaction.executeWithoutResult {
                lockMember(memberId)
                val attempt = attempts.findById(memberId).orElse(null)
                if (attempt?.state != state || !attempt.consumed || !Instant.now().isBefore(attempt.expiresAt)) {
                    throw BadRequestException("유효하지 않은 GitHub 계정 연동 요청입니다.")
                }
                val existing = integrations.findByMemberId(memberId)
                requireCanConnect(existing)
                if (integrations.existsByGithubUserId(githubUserId)) throw ConflictException("이미 연동된 GitHub 계정입니다.")
                if (existing != null) {
                    integrations.delete(existing)
                    integrations.flush()
                }
                preferences.findByMemberId(memberId)?.clearUnlinkedGithubUsage()
                integrations.saveAndFlush(GithubIntegration(memberId, githubUserId, encode(tokens)))
            }
            GithubConnectionResult.CONNECTED
        } catch (_: BadGatewayException) {
            GithubConnectionResult.FAILED
        } catch (_: ConflictException) {
            GithubConnectionResult.FAILED
        } catch (_: DataIntegrityViolationException) {
            GithubConnectionResult.FAILED
        } finally {
            transaction.executeWithoutResult {
                lockMember(memberId)
                attempts.findById(memberId).orElse(null)?.takeIf { it.state == state }?.let(attempts::delete)
            }
        }
    }

    fun disconnectGithub(memberId: Long): GithubDisconnectionResult =
        requireNotNull(
            transaction.execute {
                lockMember(memberId)
                attempts.deleteById(memberId)
                val now = Instant.now()
                val integration = integrations.findByMemberId(memberId)
                val preference = preferences.findByMemberId(memberId)
                if (integration?.status == GithubIntegrationStatus.CONNECTED) {
                    preference?.changeGithubUsage(false, now)
                } else {
                    preference?.clearUnlinkedGithubUsage()
                }
                when (integration?.status) {
                    GithubIntegrationStatus.CONNECTED -> {
                        integration.beginRevocation(now)
                        GithubDisconnectionResult.PENDING
                    }
                    GithubIntegrationStatus.REVOKING -> GithubDisconnectionResult.PENDING
                    GithubIntegrationStatus.MANUAL -> GithubDisconnectionResult.MANUAL
                    null -> GithubDisconnectionResult.COMPLETE
                }
            },
        )

    fun getPersonalGithubToken(
        memberId: Long,
        rejectedToken: String? = null,
    ): String =
        try {
            transaction.execute {
                val integration = integrations.findByMemberId(memberId)
                if (integration?.status != GithubIntegrationStatus.CONNECTED || !usesPersonalGithubUsage(memberId)) {
                    throw ConflictException("개인 GitHub 사용량 설정과 계정 연동 상태를 확인해 주세요.")
                }
                resolveCredentials(integration, Instant.now(), rejectedToken).accessToken
            } ?: throw ConflictException("GitHub 계정을 다시 연동해 주세요.")
        } catch (_: GithubCredentialsUnavailable) {
            disconnectGithub(memberId)
            throw ConflictException("GitHub 계정을 다시 연동해 주세요.")
        }

    @Scheduled(fixedDelay = 15_000)
    fun processPendingGithubRevocations() {
        if (settings.encryptor == null) return
        transaction.executeWithoutResult { attempts.deleteExpired(Instant.now()) }
        integrations.listDueRevocationMemberIds(Instant.now(), PageRequest.of(0, 32)).forEach { memberId ->
            try {
                // 갱신 토큰이 교체되면 GitHub 승인 회수 전에 먼저 저장한다.
                transaction.executeWithoutResult {
                    integrations.findByMemberId(memberId)?.takeIf { it.isRevocationDue() }?.let {
                        resolveCredentials(it, Instant.now())
                    }
                }
                transaction.executeWithoutResult {
                    val integration =
                        integrations.findByMemberId(memberId)?.takeIf { it.isRevocationDue() }
                            ?: return@executeWithoutResult
                    oauth.revokeAuthorization(decode(integration).accessToken)
                    integrations.delete(integration)
                }
            } catch (_: GithubCredentialsUnavailable) {
                transaction.executeWithoutResult {
                    integrations.findByMemberId(memberId)?.takeIf { it.isRevocationDue() }?.requireManualRevocation()
                }
            } catch (_: BadGatewayException) {
                transaction.executeWithoutResult {
                    integrations.findByMemberId(memberId)?.takeIf { it.isRevocationDue() }
                        ?.retryRevocation(Instant.now().plus(RETRY_DELAY))
                }
            } catch (exception: RuntimeException) {
                logger.warn("GitHub 권한 회수 처리 중 오류가 발생했습니다. 회원 ID={}, 오류={}", memberId, exception.javaClass.simpleName)
            }
        }
    }

    private fun lockMember(memberId: Long) {
        members.findForUpdateById(memberId) ?: throw NotFoundException("회원을 찾을 수 없습니다.")
    }

    private fun requireCanConnect(integration: GithubIntegration?) {
        if (integration != null && integration.status != GithubIntegrationStatus.MANUAL) {
            throw ConflictException("이미 연결되어 있거나 GitHub 권한을 회수 중입니다.")
        }
    }

    private fun GithubIntegration.isRevocationDue(): Boolean =
        status == GithubIntegrationStatus.REVOKING && revokeAfter?.isAfter(Instant.now()) == false

    private fun resolveCredentials(
        integration: GithubIntegration,
        now: Instant,
        rejectedToken: String? = null,
    ): GithubUserTokens {
        val tokens = decode(integration)
        if (now.isBefore(tokens.accessExpiresAt.minusSeconds(30)) && tokens.accessToken != rejectedToken) return tokens
        if (!now.isBefore(tokens.refreshExpiresAt)) throw GithubCredentialsUnavailable()
        return oauth.refresh(tokens.refreshToken).also { integration.replaceCredentials(encode(it)) }
    }

    private fun encode(tokens: GithubUserTokens): String =
        (settings.encryptor ?: throw BadGatewayException("GitHub 계정 연동이 설정되지 않았습니다."))
            .encrypt(objectMapper.writeValueAsString(tokens))

    private fun decode(integration: GithubIntegration): GithubUserTokens {
        val encryption = settings.encryptor ?: throw BadGatewayException("GitHub 계정 연동이 설정되지 않았습니다.")
        val credentials = integration.credentials ?: throw GithubCredentialsUnavailable()
        return objectMapper.readValue(encryption.decrypt(credentials), GithubUserTokens::class.java)
    }

    private fun randomString(): String = encoder.encodeToString(ByteArray(32).also(random::nextBytes))

    companion object {
        private val logger = LoggerFactory.getLogger(UserGithubIntegrationService::class.java)
        private val ATTEMPT_LIFETIME = Duration.ofMinutes(10)
        private val RETRY_DELAY = Duration.ofMinutes(1)
    }
}

enum class GithubConnectionResult { CONNECTED, CANCELLED, FAILED }

enum class GithubDisconnectionResult { PENDING, MANUAL, COMPLETE }
