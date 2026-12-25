package com.sight.service

import com.sight.core.exception.BadGatewayException
import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.domain.github.GithubCache
import com.sight.domain.github.GithubCacheType
import com.sight.repository.GithubCacheRepository
import com.sight.repository.GroupRepository
import org.springframework.stereotype.Service
import org.springframework.web.util.UriComponentsBuilder
import java.time.Instant
import java.util.Locale

@Service
class GroupRepositoryCommitsService(
    private val groupRepository: GroupRepository,
    private val githubCacheRepository: GithubCacheRepository,
    private val githubCacheStore: GithubCacheStore,
    private val githubApiFetcher: GithubApiFetcher,
    private val githubRepositorySupport: GithubRepositorySupport,
    private val githubCommitCacheSupport: GithubCommitCacheSupport,
) {
    fun listCommits(
        groupId: Long,
        requesterId: Long,
        repositoryUrl: String,
        branch: String,
        page: Int,
        refresh: Boolean,
    ): GroupRepositoryCommitsResult {
        if (repositoryUrl.isBlank()) throw BadRequestException("url은 필수입니다.")
        if (branch.isBlank()) throw BadRequestException("branch는 필수입니다.")
        if (page < 0) throw BadRequestException("page는 0 이상의 정수여야 합니다.")

        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("그룹을 찾을 수 없습니다.") }
        if (!group.hasRepositoryUrl(repositoryUrl)) {
            throw BadRequestException("그룹에 등록된 저장소가 아닙니다.")
        }
        val repository = githubRepositorySupport.parse(repositoryUrl)
        val repositoryKey = "${repository.owner}/${repository.name}".lowercase(Locale.ROOT)
        if (refresh) githubApiFetcher.checkRefreshLimit(repositoryKey)

        if (githubApiFetcher.usesPersonalGithubUsage(requesterId)) {
            val head = githubRepositorySupport.getBranchHead(repository, branch) { githubApiFetcher.getPersonal(requesterId, it) }
            val response = githubApiFetcher.getPersonal(requesterId, pageUrl(repository, head.sha, page))
            return toResult(page, parsePageResponse(response, requireCommit = page == 0))
        }

        val cacheId = githubRepositorySupport.cacheId("commits", repositoryKey, branch)
        val cached = githubCacheRepository.findById(cacheId).orElse(null)
        val cachedPages = cached?.let { githubCommitCacheSupport.decode(it.content) }.orEmpty()
        val cachedPage = cachedPages.getOrNull(page)
        if (cached != null && !refresh && !cached.isExpired(Instant.now()) && cachedPage != null) {
            return toResult(page, cachedPage)
        }

        val page0 = fetchPage0(memberId = requesterId, repository, branch, cached, cachedPages)
        if (page == 0) {
            return storePage0(
                cacheId = cacheId,
                page0 = page0,
                cached = cached,
                cachedPages = cachedPages,
                requestUrl = page0.requestUrl,
            )
        }

        if (page0.wasUnchanged && page0.sameHistory && cachedPage != null) {
            githubCacheStore.confirmUnchanged(cacheId)
            return toResult(page, cachedPage)
        }
        if (!page0.wasUnchanged && page0.sameHistory && cached != null && cachedPage != null) {
            val mergedPages =
                cachedPages.toMutableList().apply {
                    if (isEmpty()) add(page0.page) else this[0] = page0.page
                }
            githubCacheStore.store(
                id = cacheId,
                type = GithubCacheType.COMMITS,
                requestUrl = page0.requestUrl,
                content = githubCommitCacheSupport.serialize(mergedPages),
                etag = page0.etag,
            )
            return toResult(page, cachedPage)
        }

        val requestedPage =
            fetchRequestedPage(
                memberId = requesterId,
                repository = repository,
                branchHeadSha = page0.page.commits.first().sha,
                page = page,
            )
        val pages =
            if (page0.sameHistory && cached != null) {
                cachedPages.toMutableList().apply {
                    ensureSize(page + 1)
                    this[page] = requestedPage
                }
            } else {
                mutableListOf<CommitPage?>().apply {
                    ensureSize(page + 1)
                    this[page] = requestedPage
                }
            }

        if (page0.wasUnchanged && page0.sameHistory && cached != null) {
            githubCacheStore.supplement(cacheId, githubCommitCacheSupport.serialize(pages))
        } else {
            githubCacheStore.store(
                id = cacheId,
                type = GithubCacheType.COMMITS,
                requestUrl = page0.requestUrl,
                content = githubCommitCacheSupport.serialize(pages),
                etag = page0.etag,
            )
        }
        return toResult(page, requestedPage)
    }

    private fun storePage0(
        cacheId: String,
        page0: Page0Result,
        cached: GithubCache?,
        cachedPages: List<CommitPage?>,
        requestUrl: String,
    ): GroupRepositoryCommitsResult {
        if (page0.wasUnchanged && page0.sameHistory && cached != null) {
            githubCacheStore.confirmUnchanged(cacheId)
            return toResult(0, page0.page)
        }

        val pages =
            if (page0.sameHistory && cached != null) {
                cachedPages.toMutableList().apply {
                    if (isEmpty()) add(page0.page) else this[0] = page0.page
                }
            } else {
                mutableListOf(page0.page)
            }
        githubCacheStore.store(
            id = cacheId,
            type = GithubCacheType.COMMITS,
            requestUrl = requestUrl,
            content = githubCommitCacheSupport.serialize(pages),
            etag = page0.etag,
        )
        return toResult(0, page0.page)
    }

    private fun fetchPage0(
        memberId: Long,
        repository: GithubRepositorySupport.GithubRepository,
        branch: String,
        cached: GithubCache?,
        cachedPages: List<CommitPage?>,
    ): Page0Result {
        val requestUrl = pageUrl(repository, branch, 0)
        val response = githubApiFetcher.get(memberId, requestUrl, cached?.etag)
        if (response.statusCode == 304) {
            if (cached == null) throw BadGatewayException("GitHub 캐시를 확인할 수 없습니다.")
            val cachedPage0 = cachedPages.getOrNull(0)
            if (cachedPage0 != null) {
                return Page0Result(
                    page = cachedPage0,
                    etag = cached.etag,
                    sameHistory = true,
                    wasUnchanged = true,
                    requestUrl = requestUrl,
                )
            }

            val regularResponse = githubApiFetcher.get(memberId, requestUrl, null)
            val regularPage = parsePageResponse(regularResponse, requireCommit = true)
            return Page0Result(
                page = regularPage,
                etag = regularResponse.etag,
                sameHistory = true,
                wasUnchanged = false,
                requestUrl = requestUrl,
            )
        }
        val page = parsePageResponse(response, requireCommit = true)
        val cachedHead = cachedPages.getOrNull(0)?.commits?.firstOrNull()?.sha
        val currentHead = page.commits.firstOrNull()?.sha
        return Page0Result(
            page = page,
            etag = response.etag,
            sameHistory = cachedHead != null && cachedHead == currentHead,
            wasUnchanged = false,
            requestUrl = requestUrl,
        )
    }

    private fun fetchRequestedPage(
        memberId: Long,
        repository: GithubRepositorySupport.GithubRepository,
        branchHeadSha: String,
        page: Int,
    ): CommitPage {
        val requestUrl = pageUrl(repository, branchHeadSha, page)
        val response = githubApiFetcher.get(memberId, requestUrl, null)
        return parsePageResponse(response, requireCommit = false)
    }

    private fun parsePageResponse(
        response: GithubApiResponse,
        requireCommit: Boolean,
    ): CommitPage {
        if (response.statusCode == 404 || response.statusCode == 422) {
            throw NotFoundException("브랜치를 찾을 수 없습니다.")
        }
        if (response.statusCode !in 200..299) {
            throw BadGatewayException("GitHub 커밋 조회에 실패했습니다.")
        }
        val page =
            githubCommitCacheSupport.parsePage(
                response.body ?: throw BadGatewayException("GitHub 응답이 비어 있습니다."),
                response.hasNextPage,
            )
        if (requireCommit && page.commits.isEmpty()) throw NotFoundException("브랜치를 찾을 수 없습니다.")
        return page
    }

    private fun pageUrl(
        repository: GithubRepositorySupport.GithubRepository,
        sha: String,
        page: Int,
    ): String =
        UriComponentsBuilder.fromUriString(API_ROOT)
            .pathSegment("repos", repository.owner, repository.name, "commits")
            .queryParam("sha", "{sha}")
            .queryParam("per_page", COMMITS_PER_PAGE)
            .queryParam("page", page.toLong() + 1)
            .encode()
            .buildAndExpand(sha)
            .toUriString()

    private fun toResult(
        page: Int,
        commitPage: CommitPage,
    ): GroupRepositoryCommitsResult =
        GroupRepositoryCommitsResult(
            page = page,
            receivedCount = commitPage.commits.size,
            hasMore = commitPage.hasNext,
            commits =
                commitPage.commits.map { commit ->
                    GroupRepositoryCommit(
                        sha = commit.sha,
                        message = commit.message,
                    )
                },
        )

    private fun MutableList<CommitPage?>.ensureSize(size: Int) {
        while (this.size < size) add(null)
    }

    private data class Page0Result(
        val page: CommitPage,
        val etag: String?,
        val sameHistory: Boolean,
        val wasUnchanged: Boolean,
        val requestUrl: String,
    )

    companion object {
        private const val API_ROOT = "https://api.github.com"
        private const val COMMITS_PER_PAGE = 30
    }
}

data class GroupRepositoryCommitsResult(
    val page: Int,
    val receivedCount: Int,
    val hasMore: Boolean,
    val commits: List<GroupRepositoryCommit>,
)

data class GroupRepositoryCommit(
    val sha: String,
    val message: String,
)
