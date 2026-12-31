package com.sight.service

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.core.groupauth.GroupVisibility
import com.sight.domain.github.GithubCache
import com.sight.domain.github.GithubCacheType
import com.sight.domain.group.Group
import com.sight.domain.group.GroupCategory
import com.sight.repository.GithubCacheRepository
import com.sight.repository.GroupRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.given
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import java.time.Instant
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GroupRepositoryBranchesServiceTest {
    private val objectMapper = jacksonObjectMapper()
    private val groupRepository = mock<GroupRepository>()
    private val githubCacheRepository = mock<GithubCacheRepository>()
    private val githubCacheStore = mock<GithubCacheStore>()
    private val githubApiFetcher = mock<GithubApiFetcher>()
    private val repositorySupport = GithubRepositorySupport()
    private lateinit var service: GroupRepositoryBranchesService

    @BeforeEach
    fun setUp() {
        given(githubCacheStore.confirmUnchanged(any(), anyOrNull()))
            .willReturn(GithubCacheStoreResult.stored())
        service =
            GroupRepositoryBranchesService(
                groupRepository = groupRepository,
                githubCacheRepository = githubCacheRepository,
                githubCacheStore = githubCacheStore,
                githubApiFetcher = githubApiFetcher,
                githubRepositorySupport = repositorySupport,
                objectMapper = objectMapper,
            )
    }

    @Test
    fun `개인 GitHub 브랜치 조회는 공용 캐시를 읽거나 갱신하지 않는다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        given(githubApiFetcher.usesPersonalGithubUsage(MEMBER_ID)).willReturn(true)
        given(githubApiFetcher.getPersonal(eq(MEMBER_ID), any())).willReturn(
            response(body = objectMapper.readTree("""{"default_branch":"main"}""")),
            response(body = branchArray(1)),
        )

        val result = service.listBranches(GROUP_ID, MEMBER_ID, REPOSITORY_URL, false)

        assertEquals(listOf(GroupRepositoryBranch("main", isDefault = true)), result.branches)
        verify(githubApiFetcher, times(2)).getPersonal(eq(MEMBER_ID), any())
        verifyNoInteractions(githubCacheRepository, githubCacheStore)
    }

    @Test
    fun `등록된 저장소의 기본 브랜치와 브랜치 목록을 최대 100개 반환한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        given(githubCacheRepository.findById(any())).willReturn(Optional.empty())
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), isNull()))
            .willReturn(
                response(body = objectMapper.readTree("""{"default_branch":"main"}""")),
                response(body = branchArray(101)),
            )

        val result = service.listBranches(GROUP_ID, MEMBER_ID, REPOSITORY_URL, false)

        assertEquals(100, result.branches.size)
        assertEquals("main", result.branches.first().name)
        assertTrue(result.branches.first().isDefault)
        assertEquals(false, result.branches[1].isDefault)

        val urls = argumentCaptor<String>()
        verify(githubApiFetcher, times(2)).get(eq(MEMBER_ID), urls.capture(), isNull())
        assertTrue(urls.firstValue.endsWith("/repos/sight/demo"))
        assertTrue(urls.secondValue.contains("/branches?per_page=100&page=1"))
        verify(githubCacheStore, times(2)).store(any(), any(), any(), any(), anyOrNull(), anyOrNull())
    }

    @Test
    fun `유효한 기본 브랜치와 목록 캐시는 외부 호출 없이 반환한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        given(githubCacheRepository.findById(repoInfoCacheId()))
            .willReturn(Optional.of(cache(repoInfoCacheId(), "\"main\"")))
        given(githubCacheRepository.findById(branchListCacheId()))
            .willReturn(Optional.of(cache(branchListCacheId(), """["main","dev"]""")))

        val result = service.listBranches(GROUP_ID, MEMBER_ID, REPOSITORY_URL, false)

        assertEquals(listOf("main", "dev"), result.branches.map { it.name })
        assertEquals(listOf(true, false), result.branches.map { it.isDefault })
        verify(githubApiFetcher, never()).get(any(), any(), any())
        verify(githubCacheStore, never()).store(any(), any(), any(), any(), any(), anyOrNull())
    }

    @Test
    fun `refresh하면 저장된 검증자로 두 캐시를 304 재검증한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        given(githubCacheRepository.findById(repoInfoCacheId()))
            .willReturn(Optional.of(cache(repoInfoCacheId(), "\"main\"", "\"repo-etag\"")))
        given(githubCacheRepository.findById(branchListCacheId()))
            .willReturn(Optional.of(cache(branchListCacheId(), """["main"]""", "\"branches-etag\"")))
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), eq("\"repo-etag\"")))
            .willReturn(response(statusCode = 304))
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), eq("\"branches-etag\"")))
            .willReturn(response(statusCode = 304))

        val result = service.listBranches(GROUP_ID, MEMBER_ID, REPOSITORY_URL, true)

        assertEquals("main", result.branches.single().name)
        verify(githubApiFetcher).checkRefreshLimit("sight/demo")
        verify(githubCacheStore).confirmUnchanged(eq(repoInfoCacheId()), anyOrNull())
        verify(githubCacheStore).confirmUnchanged(eq(branchListCacheId()), anyOrNull())
    }

    @Test
    fun `등록되지 않은 저장소는 GitHub 호출 전에 거부한다`() {
        given(groupRepository.findById(GROUP_ID))
            .willReturn(Optional.of(group(repositoryUrls = "https://github.com/sight/other")))

        assertFailsWith<BadRequestException> {
            service.listBranches(GROUP_ID, MEMBER_ID, REPOSITORY_URL, false)
        }
        verify(githubApiFetcher, never()).get(any(), any(), any())
    }

    @Test
    fun `GitHub에서 저장소를 찾지 못하면 404를 반환한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        given(githubCacheRepository.findById(any())).willReturn(Optional.empty())
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), isNull()))
            .willReturn(response(statusCode = 404))

        assertFailsWith<NotFoundException> {
            service.listBranches(GROUP_ID, MEMBER_ID, REPOSITORY_URL, false)
        }
    }

    private fun response(
        statusCode: Int = 200,
        body: com.fasterxml.jackson.databind.JsonNode? = null,
    ) = GithubApiResponse(
        statusCode = statusCode,
        body = body,
        etag = null,
        hasNextPage = false,
        retryAfterSeconds = null,
        rateLimitRemaining = 4999,
        rateLimitResetEpochSeconds = null,
    )

    private fun branchArray(count: Int): com.fasterxml.jackson.databind.JsonNode {
        val array = objectMapper.createArrayNode()
        repeat(count) { index ->
            val item = objectMapper.createObjectNode()
            item.put("name", if (index == 0) "main" else "branch-$index")
            item.putObject("commit").put("sha", "sha-$index")
            array.add(item)
        }
        return array
    }

    private fun cache(
        id: String,
        content: String,
        etag: String? = null,
    ) = GithubCache(
        id = id,
        type = GithubCacheType.BRANCHES,
        requestUrl = "https://api.github.com/repos/sight/demo",
        content = content,
        cachedAt = Instant.now(),
        etag = etag,
    )

    private fun repoInfoCacheId(): String = repositorySupport.cacheId("branches", "repo-info", "sight/demo")

    private fun branchListCacheId(): String = repositorySupport.cacheId("branches", "list", "sight/demo")

    private fun group(repositoryUrls: String = REPOSITORY_URL) =
        Group(
            id = GROUP_ID,
            title = "테스트 그룹",
            description = null,
            category = GroupCategory.STUDY,
            interests = null,
            techStack = null,
            repositoryUrls = repositoryUrls,
            allowJoin = true,
            visibility = GroupVisibility.PUBLIC,
            authorMemberId = MEMBER_ID,
            createdAt = Instant.parse("2025-01-01T00:00:00Z"),
        )

    companion object {
        private const val GROUP_ID = 101L
        private const val MEMBER_ID = 200L
        private const val REPOSITORY_URL = "https://github.com/sight/demo"
    }
}
