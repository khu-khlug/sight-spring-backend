package com.sight.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.client.RestTemplateBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.security.crypto.encrypt.Encryptors
import java.net.URI
import java.time.Duration

@Configuration
@EnableScheduling
@EnableConfigurationProperties(GithubOAuthSettings::class)
class GithubOAuthConfig {
    @Bean
    fun githubRestTemplate(builder: RestTemplateBuilder) =
        builder.setConnectTimeout(Duration.ofSeconds(5)).setReadTimeout(Duration.ofSeconds(15)).build()
}

@ConfigurationProperties("github.oauth")
class GithubOAuthSettings(
    val clientId: String = "",
    val clientSecret: String = "",
    val callbackUrl: String = "",
    encryptionPassword: String = "",
    encryptionSalt: String = "",
) {
    val encryptor =
        if (listOf(clientId, clientSecret, callbackUrl, encryptionPassword, encryptionSalt).all(String::isBlank)) {
            null
        } else {
            require(listOf(clientId, clientSecret, callbackUrl, encryptionPassword, encryptionSalt).all(String::isNotBlank)) {
                "GitHub 계정 연동 설정을 모두 입력해야 합니다."
            }
            val callback = URI(callbackUrl)
            val localHttp = callback.scheme == "http" && callback.host in setOf("localhost", "127.0.0.1")
            require(callback.host != null && callback.rawUserInfo == null && (callback.scheme == "https" || localHttp)) {
                "GitHub 콜백 주소에는 HTTPS 주소를 설정해야 합니다."
            }
            Encryptors.delux(encryptionPassword, encryptionSalt)
        }
}
