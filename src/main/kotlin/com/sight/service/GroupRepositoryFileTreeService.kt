package com.sight.service

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.sight.core.exception.BadGatewayException
import com.sight.core.exception.BadRequestException
import com.sight.core.exception.InternalServerErrorException
import com.sight.core.exception.NotFoundException
import com.sight.domain.github.GithubCacheType
import com.sight.repository.GithubCacheRepository
import com.sight.repository.GroupRepository
import org.springframework.stereotype.Service
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale

@Service
class GroupRepositoryFileTreeService(
    private val groupRepository: GroupRepository,
    private val githubCacheRepository: GithubCacheRepository,
    private val githubCacheStore: GithubCacheStore,
    private val githubApiFetcher: GithubApiFetcher,
    private val objectMapper: ObjectMapper,
) {
    fun getFileTree(
        groupId: Long,
        requesterId: Long,
        repositoryUrl: String,
        branch: String?,
        commitSha: String?,
        refresh: Boolean,
    ): GroupRepositoryFileTreeResult {
        if ((branch == null) == (commitSha == null)) {
            throw BadRequestException("branch와 commitSha 중 하나만 지정해야 합니다.")
        }
        if (commitSha != null && !COMMIT_SHA_PATTERN.matches(commitSha)) {
            throw BadRequestException("commitSha는 7~40자의 16진수여야 합니다.")
        }
        if (branch != null && branch.isBlank()) {
            throw BadRequestException("branch 값이 필요합니다.")
        }
        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("그룹을 찾을 수 없습니다.") }
        if (!group.hasRepositoryUrl(repositoryUrl)) {
            throw BadRequestException("그룹에 등록된 저장소가 아닙니다.")
        }
        val repository = parseGithubRepository(repositoryUrl)
        val repositoryKey = "${repository.owner}/${repository.name}".lowercase(Locale.ROOT)
        if (refresh) githubApiFetcher.checkRefreshLimit(repositoryKey)

        val branchHead =
            branch?.let {
                getBranchHead(
                    memberId = requesterId,
                    repository = repository,
                    repositoryKey = repositoryKey,
                    branch = it,
                    refresh = refresh,
                )
            }
        val selectedCommit = branchHead?.sha ?: requireNotNull(commitSha)

        return getCachedFileTree(
            memberId = requesterId,
            repository = repository,
            repositoryKey = repositoryKey,
            commitSha = selectedCommit,
            rootTreeSha = branchHead?.treeSha,
        )
    }

    private fun getBranchHead(
        memberId: Long,
        repository: GithubRepository,
        repositoryKey: String,
        branch: String,
        refresh: Boolean,
    ): BranchHead {
        val key = cacheId("commits", repositoryKey, branch)
        val cached = githubCacheRepository.findById(key).orElse(null)
        if (cached != null && !refresh && !cached.isExpired(Instant.now())) {
            return decodeCommitPages(cached.content).firstOrNull()?.commits?.firstOrNull()?.let {
                BranchHead(it.sha, it.treeSha)
            } ?: throw NotFoundException("브랜치를 찾을 수 없습니다.")
        }

        val requestUrl =
            UriComponentsBuilder.fromUriString(API_ROOT)
                .pathSegment("repos", repository.owner, repository.name, "commits")
                .queryParam("sha", "{branch}")
                .queryParam("per_page", COMMITS_PER_PAGE)
                .queryParam("page", 1)
                .encode()
                .buildAndExpand(branch)
                .toUriString()
        val response = githubApiFetcher.get(memberId, requestUrl, cached?.etag)
        if (response.statusCode == 304) {
            if (cached == null) throw BadGatewayException("GitHub 캐시를 확인할 수 없습니다.")
            githubCacheStore.confirmUnchanged(key)
            return decodeCommitPages(cached.content).firstOrNull()?.commits?.firstOrNull()?.let {
                BranchHead(it.sha, it.treeSha)
            } ?: throw NotFoundException("브랜치를 찾을 수 없습니다.")
        }
        if (response.statusCode == 404 || response.statusCode == 422) {
            throw NotFoundException("브랜치를 찾을 수 없습니다.")
        }
        if (response.statusCode !in 200..299) throw BadGatewayException("GitHub 브랜치 커밋 조회에 실패했습니다.")

        val page =
            parseCommitPage(
                response.body ?: throw BadGatewayException("GitHub 응답이 비어 있습니다."),
                response.hasNextPage,
            )
        val headSha = page.commits.firstOrNull()?.sha ?: throw NotFoundException("브랜치를 찾을 수 없습니다.")
        val previousPages = cached?.let { decodeCommitPages(it.content) }.orEmpty()
        val sameHistory = previousPages.firstOrNull()?.commits?.firstOrNull()?.sha == headSha
        val pages =
            if (sameHistory) {
                previousPages.toMutableList().apply {
                    if (isEmpty()) add(page) else this[0] = page
                }
            } else {
                mutableListOf(page)
            }
        githubCacheStore.store(
            id = key,
            type = GithubCacheType.COMMITS,
            requestUrl = requestUrl,
            content = serialize(pages),
            etag = response.etag,
        )
        val headTreeSha = page.commits.first().treeSha
        return BranchHead(headSha, headTreeSha)
    }

    private fun getCachedFileTree(
        memberId: Long,
        repository: GithubRepository,
        repositoryKey: String,
        commitSha: String,
        rootTreeSha: String?,
    ): GroupRepositoryFileTreeResult {
        val cacheId = cacheId("tree", repositoryKey, commitSha)
        githubCacheRepository.findById(cacheId).orElse(null)?.let { cache ->
            return try {
                objectMapper.readValue(cache.content, GroupRepositoryFileTreeResult::class.java)
            } catch (exception: JsonProcessingException) {
                throw BadGatewayException("저장된 GitHub 파일 트리 캐시를 읽을 수 없습니다.")
            }
        }

        val commitDetails =
            if (rootTreeSha == null) {
                getCommitDetails(memberId, repository, commitSha)
            } else {
                CommitDetails(commitSha, rootTreeSha)
            }
        val treeUrl =
            UriComponentsBuilder.fromUriString(API_ROOT)
                .pathSegment("repos", repository.owner, repository.name, "git", "trees", commitDetails.treeSha)
                .queryParam("recursive", "1")
                .build()
                .encode()
                .toUriString()
        val response = githubApiFetcher.get(memberId, treeUrl, null)
        if (response.statusCode == 404 || response.statusCode == 422) {
            throw NotFoundException("커밋을 찾을 수 없습니다.")
        }
        if (response.statusCode !in 200..299) throw BadGatewayException("GitHub 파일 트리 조회에 실패했습니다.")

        val body = response.body ?: throw BadGatewayException("GitHub 응답이 비어 있습니다.")
        if (!body.isObject || !body.path("truncated").isBoolean || !body.path("tree").isArray) {
            throw BadGatewayException("GitHub 파일 트리 응답이 올바르지 않습니다.")
        }
        val entries =
            body.path("tree").mapNotNull { item ->
                val type =
                    when (item.path("type").asText()) {
                        "blob" -> "file"
                        "tree" -> "dir"
                        "commit" -> return@mapNotNull null
                        else -> throw BadGatewayException("GitHub 파일 트리 항목 유형이 올바르지 않습니다.")
                    }
                val pathNode = item.path("path")
                val path = pathNode.asText()
                if (!pathNode.isTextual || path.isBlank()) throw BadGatewayException("GitHub 파일 경로 응답이 올바르지 않습니다.")
                GroupRepositoryFileTreeEntry(
                    path = path,
                    type = type,
                    rawUrl = if (type == "file") rawFileUrl(repository, commitDetails.commitSha, path) else null,
                )
            }
        val result =
            GroupRepositoryFileTreeResult(
                commitSha = commitDetails.commitSha,
                truncated = body.path("truncated").asBoolean(false),
                entries = entries,
            )
        githubCacheStore.store(
            id = cacheId,
            type = GithubCacheType.FILE_TREE,
            requestUrl = treeUrl,
            content = serialize(result),
            etag = null,
        )
        return result
    }

    private fun getCommitDetails(
        memberId: Long,
        repository: GithubRepository,
        commitSha: String,
    ): CommitDetails {
        val url =
            UriComponentsBuilder.fromUriString(API_ROOT)
                .pathSegment("repos", repository.owner, repository.name, "git", "commits", commitSha)
                .build()
                .encode()
                .toUriString()
        val response = githubApiFetcher.get(memberId, url, null)
        if (response.statusCode == 404 || response.statusCode == 422) {
            throw NotFoundException("커밋을 찾을 수 없습니다.")
        }
        if (response.statusCode !in 200..299) throw BadGatewayException("GitHub 커밋 조회에 실패했습니다.")
        val body = response.body ?: throw BadGatewayException("GitHub 커밋 응답이 올바르지 않습니다.")
        val resolvedCommitSha = body.path("sha").asText()
        val treeSha = body.path("tree").path("sha").asText()
        if (!COMMIT_SHA_PATTERN.matches(resolvedCommitSha) || treeSha.isBlank()) {
            throw BadGatewayException("GitHub 커밋 응답이 올바르지 않습니다.")
        }
        return CommitDetails(resolvedCommitSha, treeSha)
    }

    private fun parseCommitPage(
        body: com.fasterxml.jackson.databind.JsonNode,
        hasNext: Boolean,
    ): CommitPage {
        if (!body.isArray) throw BadGatewayException("GitHub 커밋 응답이 올바르지 않습니다.")
        val commits =
            body.map { item ->
                val sha = item.path("sha").asText()
                val message = item.path("commit").path("message").asText()
                val treeSha = item.path("commit").path("tree").path("sha").asText()
                if (sha.isBlank() || treeSha.isBlank()) throw BadGatewayException("GitHub 커밋 응답이 올바르지 않습니다.")
                CommitSummary(sha, message, treeSha)
            }
        return CommitPage(hasNext = hasNext, commits = commits)
    }

    private fun decodeCommitPages(content: String): List<CommitPage?> =
        try {
            objectMapper.readValue(content, object : TypeReference<List<CommitPage?>>() {})
        } catch (exception: JsonProcessingException) {
            throw BadGatewayException("저장된 GitHub 브랜치 캐시를 읽을 수 없습니다.")
        }

    private fun serialize(value: Any): String =
        try {
            objectMapper.writeValueAsString(value)
        } catch (exception: JsonProcessingException) {
            throw InternalServerErrorException("GitHub 응답을 캐시에 저장할 수 없습니다.")
        }

    private fun rawFileUrl(
        repository: GithubRepository,
        commitSha: String,
        path: String,
    ): String {
        val encodedPath = path.split('/').joinToString("/") { encodePathSegment(it) }
        return "https://raw.githubusercontent.com/${encodePathSegment(repository.owner)}/${encodePathSegment(repository.name)}/" +
            "${encodePathSegment(commitSha)}/$encodedPath"
    }

    private fun encodePathSegment(value: String): String = java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    private fun parseGithubRepository(repositoryUrl: String): GithubRepository {
        val uri =
            try {
                URI(repositoryUrl)
            } catch (exception: URISyntaxException) {
                throw BadRequestException("저장소 URL이 올바르지 않습니다.")
            }
        if (
            uri.scheme !in setOf("https", "http") ||
            !uri.host.equals("github.com", ignoreCase = true) ||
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

    private fun cacheId(vararg parts: String): String {
        val value = parts.joinToString("\u0000")
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private data class GithubRepository(
        val owner: String,
        val name: String,
    )

    private data class BranchHead(
        val sha: String,
        val treeSha: String,
    )

    private data class CommitDetails(
        val commitSha: String,
        val treeSha: String,
    )

    companion object {
        private const val API_ROOT = "https://api.github.com"
        private const val COMMITS_PER_PAGE = 30
        private val COMMIT_SHA_PATTERN = Regex("[0-9a-fA-F]{7,40}")
        private val REPOSITORY_PART_PATTERN = Regex("[A-Za-z0-9_.-]+")
    }
}

data class GroupRepositoryFileTreeResult(
    val commitSha: String,
    val truncated: Boolean,
    val entries: List<GroupRepositoryFileTreeEntry>,
)

data class GroupRepositoryFileTreeEntry(
    val path: String,
    val type: String,
    val rawUrl: String?,
)

data class CommitSummary(
    val sha: String,
    val message: String,
    val treeSha: String,
)

data class CommitPage(
    val hasNext: Boolean,
    val commits: List<CommitSummary>,
)
