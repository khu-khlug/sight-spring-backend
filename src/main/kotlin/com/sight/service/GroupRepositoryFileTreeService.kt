package com.sight.service

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.sight.core.exception.BadGatewayException
import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.domain.github.GithubCacheType
import com.sight.repository.GithubCacheRepository
import com.sight.repository.GroupRepository
import org.springframework.stereotype.Service
import org.springframework.web.util.UriComponentsBuilder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Locale

@Service
class GroupRepositoryFileTreeService(
    private val groupRepository: GroupRepository,
    private val githubCacheRepository: GithubCacheRepository,
    private val githubCacheStore: GithubCacheStore,
    private val githubApiFetcher: GithubApiFetcher,
    private val githubRepositorySupport: GithubRepositorySupport,
    private val githubCommitCacheSupport: GithubCommitCacheSupport,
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
        val repository = githubRepositorySupport.parse(repositoryUrl)
        val repositoryKey = "${repository.owner}/${repository.name}".lowercase(Locale.ROOT)
        if (refresh) githubApiFetcher.checkRefreshLimit(repositoryKey)
        val personal = githubApiFetcher.usesPersonalGithubUsage(requesterId)

        val branchHead =
            branch?.let {
                getBranchHead(
                    memberId = requesterId,
                    repository = repository,
                    repositoryKey = repositoryKey,
                    branch = it,
                    refresh = refresh,
                    personal = personal,
                )
            }
        val selectedCommit = branchHead?.sha ?: requireNotNull(commitSha)

        return getCachedFileTree(
            memberId = requesterId,
            repository = repository,
            repositoryKey = repositoryKey,
            commitSha = selectedCommit,
            rootTreeSha = branchHead?.treeSha,
            personal = personal,
        )
    }

    private fun getBranchHead(
        memberId: Long,
        repository: GithubRepositorySupport.GithubRepository,
        repositoryKey: String,
        branch: String,
        refresh: Boolean,
        personal: Boolean,
    ): BranchHead {
        if (personal) {
            val head = githubRepositorySupport.getBranchHead(repository, branch) { githubApiFetcher.getPersonal(memberId, it) }
            return BranchHead(head.sha, head.treeSha)
        }
        val key = githubRepositorySupport.cacheId("commits", repositoryKey, branch)
        val cached = githubCacheRepository.findById(key).orElse(null)
        if (cached != null && !refresh && !cached.isExpired(Instant.now())) {
            return githubCommitCacheSupport.decode(cached.content).firstOrNull()?.commits?.firstOrNull()?.let {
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
            val result = githubCacheStore.confirmUnchanged(key, cached.cachedAt)
            val content = if (result.stored) cached.content else result.latest?.content
            return githubCommitCacheSupport.decode(content ?: throw BadGatewayException("GitHub 캐시를 확인할 수 없습니다."))
                .firstOrNull()?.commits?.firstOrNull()?.let {
                    BranchHead(it.sha, it.treeSha)
                } ?: throw NotFoundException("브랜치를 찾을 수 없습니다.")
        }
        if (response.statusCode == 404 || response.statusCode == 422) {
            throw NotFoundException("브랜치를 찾을 수 없습니다.")
        }
        if (response.statusCode !in 200..299) throw BadGatewayException("GitHub 브랜치 커밋 조회에 실패했습니다.")

        val page =
            githubCommitCacheSupport.parsePage(
                response.body ?: throw BadGatewayException("GitHub 응답이 비어 있습니다."),
                response.hasNextPage,
            )
        val headSha = page.commits.firstOrNull()?.sha ?: throw NotFoundException("브랜치를 찾을 수 없습니다.")
        val previousPages = cached?.let { githubCommitCacheSupport.decode(it.content) }.orEmpty()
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
            content = githubCommitCacheSupport.serialize(pages),
            etag = response.etag,
            expectedCachedAt = cached?.cachedAt,
        )
        val headTreeSha = page.commits.first().treeSha
        return BranchHead(headSha, headTreeSha)
    }

    private fun getCachedFileTree(
        memberId: Long,
        repository: GithubRepositorySupport.GithubRepository,
        repositoryKey: String,
        commitSha: String,
        rootTreeSha: String?,
        personal: Boolean,
    ): GroupRepositoryFileTreeResult {
        val cacheId = githubRepositorySupport.cacheId("tree", repositoryKey, commitSha)
        val cached = if (personal) null else githubCacheRepository.findById(cacheId).orElse(null)
        cached?.let { cache ->
            return try {
                objectMapper.readValue(cache.content, GroupRepositoryFileTreeResult::class.java)
            } catch (exception: JsonProcessingException) {
                throw BadGatewayException("저장된 GitHub 파일 트리 캐시를 읽을 수 없습니다.")
            }
        }

        val commitDetails =
            if (rootTreeSha == null) {
                getCommitDetails(memberId, repository, commitSha, personal)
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
        val response = fetchGithub(memberId, treeUrl, personal)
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
        if (!personal) {
            githubCacheStore.store(
                id = cacheId,
                type = GithubCacheType.FILE_TREE,
                requestUrl = treeUrl,
                content = objectMapper.writeValueAsString(result),
                etag = null,
            )
        }
        return result
    }

    private fun getCommitDetails(
        memberId: Long,
        repository: GithubRepositorySupport.GithubRepository,
        commitSha: String,
        personal: Boolean,
    ): CommitDetails {
        val url =
            UriComponentsBuilder.fromUriString(API_ROOT)
                .pathSegment("repos", repository.owner, repository.name, "git", "commits", commitSha)
                .build()
                .encode()
                .toUriString()
        val response = fetchGithub(memberId, url, personal)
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

    private fun fetchGithub(
        memberId: Long,
        url: String,
        personal: Boolean,
    ): GithubApiResponse = if (personal) githubApiFetcher.getPersonal(memberId, url) else githubApiFetcher.get(memberId, url, null)

    private fun rawFileUrl(
        repository: GithubRepositorySupport.GithubRepository,
        commitSha: String,
        path: String,
    ): String {
        val encodedPath = path.split('/').joinToString("/") { encodePathSegment(it) }
        return "https://raw.githubusercontent.com/${encodePathSegment(repository.owner)}/${encodePathSegment(repository.name)}/" +
            "${encodePathSegment(commitSha)}/$encodedPath"
    }

    private fun encodePathSegment(value: String): String = java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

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
