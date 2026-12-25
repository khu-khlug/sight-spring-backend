package com.sight.service

import com.sight.core.exception.BadGatewayException
import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import org.springframework.stereotype.Service
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

@Service
class GithubRepositorySupport {
    fun parse(repositoryUrl: String): GithubRepository {
        val uri =
            try {
                URI(repositoryUrl)
            } catch (exception: URISyntaxException) {
                throw BadRequestException("저장소 URL이 올바르지 않습니다.")
            }
        if (
            uri.scheme !in setOf("https", "http") ||
            uri.host?.equals("github.com", ignoreCase = true) != true ||
            uri.port !in setOf(-1, 80, 443) ||
            uri.rawUserInfo != null ||
            uri.rawQuery != null ||
            uri.rawFragment != null
        ) {
            throw BadRequestException("GitHub 저장소 URL이 올바르지 않습니다.")
        }
        val segments = uri.rawPath.trim('/').split('/')
        if (
            segments.size != 2 ||
            segments.any { it == "." || it == ".." || !REPOSITORY_PART_PATTERN.matches(it) }
        ) {
            throw BadRequestException("GitHub 저장소 URL이 올바르지 않습니다.")
        }
        val repo = segments[1].let { if (it.endsWith(".git", ignoreCase = true)) it.dropLast(4) else it }
        if (repo.isBlank()) throw BadRequestException("GitHub 저장소 URL이 올바르지 않습니다.")
        return GithubRepository(segments[0], repo)
    }

    fun cacheId(vararg parts: String): String {
        val value = parts.joinToString("\u0000")
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    internal fun getBranchHead(
        repository: GithubRepository,
        branch: String,
        fetch: (String) -> GithubApiResponse,
    ): CommitSummary {
        val url =
            UriComponentsBuilder.fromUriString("https://api.github.com")
                .pathSegment("repos", repository.owner, repository.name, "branches", "{branch}")
                .encode().buildAndExpand(branch).toUriString()
        val response = fetch(url)
        if (response.statusCode == 404) throw NotFoundException("브랜치를 찾을 수 없습니다.")
        if (response.statusCode != 200) throw BadGatewayException("GitHub 브랜치 조회에 실패했습니다.")
        val commit = response.body?.path("commit") ?: throw BadGatewayException("GitHub 브랜치 응답이 올바르지 않습니다.")
        val sha = commit.path("sha").asText()
        val treeSha = commit.path("commit").path("tree").path("sha").asText()
        if (sha.isBlank() || treeSha.isBlank()) throw BadGatewayException("GitHub 브랜치 응답이 올바르지 않습니다.")
        return CommitSummary(sha, commit.path("commit").path("message").asText(), treeSha)
    }

    data class GithubRepository(
        val owner: String,
        val name: String,
    )

    companion object {
        private val REPOSITORY_PART_PATTERN = Regex("[A-Za-z0-9_.-]+")
    }
}
