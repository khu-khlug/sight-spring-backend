package com.sight.service

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.sight.core.exception.BadGatewayException
import com.sight.core.exception.BadRequestException
import com.sight.core.exception.InternalServerErrorException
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
class GroupRepositoryBranchesService(
    private val groupRepository: GroupRepository,
    private val githubCacheRepository: GithubCacheRepository,
    private val githubCacheStore: GithubCacheStore,
    private val githubApiFetcher: GithubApiFetcher,
    private val githubRepositorySupport: GithubRepositorySupport,
    private val objectMapper: ObjectMapper,
) {
    fun listBranches(
        groupId: Long,
        requesterId: Long,
        repositoryUrl: String,
        refresh: Boolean,
    ): GroupRepositoryBranchesResult {
        if (repositoryUrl.isBlank()) throw BadRequestException("url은 필수입니다.")
        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("그룹을 찾을 수 없습니다.") }
        if (!group.hasRepositoryUrl(repositoryUrl)) {
            throw BadRequestException("그룹에 등록된 저장소가 아닙니다.")
        }
        val repository = githubRepositorySupport.parse(repositoryUrl)
        val repositoryKey = "${repository.owner}/${repository.name}".lowercase(Locale.ROOT)
        if (refresh) githubApiFetcher.checkRefreshLimit(repositoryKey)

        if (githubApiFetcher.usesPersonalGithubUsage(requesterId)) {
            val defaultBranch = parseDefaultBranch(personalBody(requesterId, repositoryInfoUrl(repository)))
            val branchNames = parseBranchNames(personalBody(requesterId, branchListUrl(repository)))
            return toResult(defaultBranch, branchNames)
        }

        val repoInfoCacheId = githubRepositorySupport.cacheId("branches", "repo-info", repositoryKey)
        val branchListCacheId = githubRepositorySupport.cacheId("branches", "list", repositoryKey)
        val repoInfoCache = githubCacheRepository.findById(repoInfoCacheId).orElse(null)
        val branchListCache = githubCacheRepository.findById(branchListCacheId).orElse(null)

        val defaultBranch =
            fetchDefaultBranch(
                memberId = requesterId,
                repository = repository,
                cacheId = repoInfoCacheId,
                cached = repoInfoCache,
                refresh = refresh,
            )
        val branchNames =
            fetchBranchNames(
                memberId = requesterId,
                repository = repository,
                cacheId = branchListCacheId,
                cached = branchListCache,
                refresh = refresh,
            )

        return toResult(defaultBranch, branchNames)
    }

    private fun toResult(
        defaultBranch: String,
        branchNames: List<String>,
    ) = GroupRepositoryBranchesResult(
        branches =
            branchNames.map { name ->
                GroupRepositoryBranch(
                    name = name,
                    isDefault = name == defaultBranch,
                )
            },
    )

    private fun personalBody(
        memberId: Long,
        url: String,
    ): JsonNode? {
        val response = githubApiFetcher.getPersonal(memberId, url)
        if (response.statusCode == 404) throw NotFoundException("저장소를 찾을 수 없습니다.")
        if (response.statusCode !in 200..299) throw BadGatewayException("GitHub 저장소 조회에 실패했습니다.")
        return response.body
    }

    private fun fetchDefaultBranch(
        memberId: Long,
        repository: GithubRepositorySupport.GithubRepository,
        cacheId: String,
        cached: GithubCache?,
        refresh: Boolean,
    ): String {
        if (cached != null && !refresh && !cached.isExpired(Instant.now())) {
            return decodeString(cached.content)
        }
        val requestUrl = repositoryInfoUrl(repository)
        val response = githubApiFetcher.get(memberId, requestUrl, cached?.etag)
        if (response.statusCode == 304) {
            if (cached == null) throw BadGatewayException("GitHub 캐시를 확인할 수 없습니다.")
            val result = githubCacheStore.confirmUnchanged(cacheId, cached.cachedAt)
            if (!result.stored) {
                val latest = result.latest ?: throw BadGatewayException("GitHub 캐시를 확인할 수 없습니다.")
                return decodeString(latest.content)
            }
            return decodeString(cached.content)
        }
        if (response.statusCode == 404 || response.statusCode == 422) {
            throw NotFoundException("저장소를 찾을 수 없습니다.")
        }
        if (response.statusCode !in 200..299) {
            throw BadGatewayException("GitHub 저장소 조회에 실패했습니다.")
        }
        val defaultBranch = parseDefaultBranch(response.body)
        githubCacheStore.store(
            id = cacheId,
            type = GithubCacheType.BRANCHES,
            requestUrl = requestUrl,
            content = serialize(defaultBranch),
            etag = response.etag,
            expectedCachedAt = cached?.cachedAt,
        )
        return defaultBranch
    }

    private fun fetchBranchNames(
        memberId: Long,
        repository: GithubRepositorySupport.GithubRepository,
        cacheId: String,
        cached: GithubCache?,
        refresh: Boolean,
    ): List<String> {
        if (cached != null && !refresh && !cached.isExpired(Instant.now())) {
            return decodeStringList(cached.content)
        }
        val requestUrl = branchListUrl(repository)
        val response = githubApiFetcher.get(memberId, requestUrl, cached?.etag)
        if (response.statusCode == 304) {
            if (cached == null) throw BadGatewayException("GitHub 캐시를 확인할 수 없습니다.")
            val result = githubCacheStore.confirmUnchanged(cacheId, cached.cachedAt)
            if (!result.stored) {
                val latest = result.latest ?: throw BadGatewayException("GitHub 캐시를 확인할 수 없습니다.")
                return decodeStringList(latest.content)
            }
            return decodeStringList(cached.content)
        }
        if (response.statusCode == 404 || response.statusCode == 422) {
            throw NotFoundException("저장소를 찾을 수 없습니다.")
        }
        if (response.statusCode !in 200..299) {
            throw BadGatewayException("GitHub 브랜치 목록 조회에 실패했습니다.")
        }
        val names = parseBranchNames(response.body)
        githubCacheStore.store(
            id = cacheId,
            type = GithubCacheType.BRANCHES,
            requestUrl = requestUrl,
            content = serialize(names),
            etag = response.etag,
            expectedCachedAt = cached?.cachedAt,
        )
        return names
    }

    private fun parseDefaultBranch(body: JsonNode?): String {
        val defaultBranch = body?.path("default_branch")?.asText()
        if (body == null || !body.isObject || body.path("default_branch").isNull || defaultBranch.isNullOrBlank()) {
            throw BadGatewayException("GitHub 저장소 응답이 올바르지 않습니다.")
        }
        return defaultBranch
    }

    private fun parseBranchNames(body: JsonNode?): List<String> {
        if (body == null || !body.isArray) {
            throw BadGatewayException("GitHub 브랜치 목록 응답이 올바르지 않습니다.")
        }
        return body.take(BRANCH_LIMIT).map { item ->
            val name = item.path("name").asText()
            if (!item.path("name").isTextual || name.isBlank()) {
                throw BadGatewayException("GitHub 브랜치 이름 응답이 올바르지 않습니다.")
            }
            name
        }
    }

    private fun decodeString(content: String): String =
        try {
            objectMapper.readValue(content, String::class.java)
        } catch (exception: JsonProcessingException) {
            throw BadGatewayException("저장된 GitHub 기본 브랜치 캐시를 읽을 수 없습니다.")
        }

    private fun decodeStringList(content: String): List<String> =
        try {
            objectMapper.readValue(content, object : TypeReference<List<String>>() {})
        } catch (exception: JsonProcessingException) {
            throw BadGatewayException("저장된 GitHub 브랜치 목록 캐시를 읽을 수 없습니다.")
        }

    private fun serialize(value: Any): String =
        try {
            objectMapper.writeValueAsString(value)
        } catch (exception: JsonProcessingException) {
            throw InternalServerErrorException("GitHub 응답을 캐시에 저장할 수 없습니다.")
        }

    private fun repositoryInfoUrl(repository: GithubRepositorySupport.GithubRepository): String =
        UriComponentsBuilder.fromUriString(API_ROOT)
            .pathSegment("repos", repository.owner, repository.name)
            .build()
            .encode()
            .toUriString()

    private fun branchListUrl(repository: GithubRepositorySupport.GithubRepository): String =
        UriComponentsBuilder.fromUriString(API_ROOT)
            .pathSegment("repos", repository.owner, repository.name, "branches")
            .queryParam("per_page", BRANCH_LIMIT)
            .queryParam("page", 1)
            .build()
            .encode()
            .toUriString()

    companion object {
        private const val API_ROOT = "https://api.github.com"
        private const val BRANCH_LIMIT = 100
    }
}

data class GroupRepositoryBranchesResult(
    val branches: List<GroupRepositoryBranch>,
)

data class GroupRepositoryBranch(
    val name: String,
    val isDefault: Boolean,
)
