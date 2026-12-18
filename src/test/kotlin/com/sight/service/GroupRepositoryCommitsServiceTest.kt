package com.sight.service

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.sight.core.exception.BadRequestException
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
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.given
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import java.time.Instant
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GroupRepositoryCommitsServiceTest {
    private val objectMapper = jacksonObjectMapper()
    private val groupRepository = mock<GroupRepository>()
    private val githubCacheRepository = mock<GithubCacheRepository>()
    private val githubCacheStore = mock<GithubCacheStore>()
    private val githubApiFetcher = mock<GithubApiFetcher>()
    private val repositorySupport = GithubRepositorySupport()
    private val commitCacheSupport = GithubCommitCacheSupport(objectMapper)
    private lateinit var service: GroupRepositoryCommitsService

    @BeforeEach
    fun setUp() {
        service =
            GroupRepositoryCommitsService(
                groupRepository = groupRepository,
                githubCacheRepository = githubCacheRepository,
                githubCacheStore = githubCacheStore,
                githubApiFetcher = githubApiFetcher,
                githubRepositorySupport = repositorySupport,
                githubCommitCacheSupport = commitCacheSupport,
            )
    }

    @Test
    fun `page가 0 이상 정수가 아니거나 branch가 비어 있으면 외부 호출 전에 거부한다`() {
        assertFailsWith<BadRequestException> {
            service.listCommits(GROUP_ID, MEMBER_ID, REPOSITORY_URL, "", 0, false)
        }
        assertFailsWith<BadRequestException> {
            service.listCommits(GROUP_ID, MEMBER_ID, REPOSITORY_URL, "main", -1, false)
        }
        verify(githubApiFetcher, never()).get(any(), any(), any())
    }

    @Test
    fun `유효한 캐시에는 요청한 페이지만 외부 호출 없이 반환한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        val pages =
            listOf(
                commitPage(HEAD_SHA, "head", true),
                commitPage(PAGE_ONE_SHA, "page one", false),
            )
        given(githubCacheRepository.findById(cacheId())).willReturn(
            Optional.of(cache(content = commitCacheSupport.serialize(pages))),
        )

        val result = service.listCommits(GROUP_ID, MEMBER_ID, REPOSITORY_URL, BRANCH, 1, false)

        assertEquals(1, result.page)
        assertEquals(1, result.receivedCount)
        assertEquals(false, result.hasMore)
        assertEquals(PAGE_ONE_SHA, result.commits.single().sha)
        verify(githubApiFetcher, never()).get(any(), any(), any())
    }

    @Test
    fun `캐시에 없는 page는 0페이지로 현재 이력을 확인한 뒤 요청 페이지를 조회한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        given(githubCacheRepository.findById(cacheId())).willReturn(Optional.empty())
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), isNull()))
            .willReturn(
                response(
                    body = commitArray(HEAD_SHA, "head"),
                    etag = "\"page-zero\"",
                    hasNext = true,
                ),
                response(
                    body = commitArray(PAGE_ONE_SHA, "page one"),
                    etag = null,
                    hasNext = false,
                ),
            )

        val result = service.listCommits(GROUP_ID, MEMBER_ID, REPOSITORY_URL, BRANCH, 1, false)

        assertEquals(PAGE_ONE_SHA, result.commits.single().sha)
        val urls = argumentCaptor<String>()
        verify(githubApiFetcher, times(2)).get(eq(MEMBER_ID), urls.capture(), isNull())
        assertTrue(urls.firstValue.contains("sha=feature%2Ftree"))
        assertTrue(urls.secondValue.contains("sha=$HEAD_SHA"))

        val content = argumentCaptor<String>()
        verify(githubCacheStore).store(
            eq(cacheId()),
            eq(GithubCacheType.COMMITS),
            any(),
            content.capture(),
            eq("\"page-zero\""),
        )
        val savedPages = commitCacheSupport.decode(content.firstValue)
        assertEquals(null, savedPages[0])
        assertEquals(PAGE_ONE_SHA, savedPages[1]?.commits?.single()?.sha)
    }

    @Test
    fun `304 확인 뒤 요청 페이지가 없으면 기존 이력에 추가한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        val pages = listOf(commitPage(HEAD_SHA, "head", true))
        given(githubCacheRepository.findById(cacheId())).willReturn(
            Optional.of(cache(content = commitCacheSupport.serialize(pages), etag = "\"etag\"")),
        )
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), eq("\"etag\"")))
            .willReturn(response(statusCode = 304))
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), isNull()))
            .willReturn(response(body = commitArray(PAGE_ONE_SHA, "page one"), hasNext = false))

        val result = service.listCommits(GROUP_ID, MEMBER_ID, REPOSITORY_URL, BRANCH, 1, false)

        assertEquals(PAGE_ONE_SHA, result.commits.single().sha)
        verify(githubCacheStore).supplement(eq(cacheId()), any())
    }

    @Test
    fun `다른 이력의 요청 페이지는 이전 페이지를 버리고 요청 인덱스만 저장한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        val oldPages = listOf(commitPage(OLD_HEAD_SHA, "old head", true))
        given(githubCacheRepository.findById(cacheId())).willReturn(
            Optional.of(cache(content = commitCacheSupport.serialize(oldPages), etag = "\"old-etag\"")),
        )
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), eq("\"old-etag\"")))
            .willReturn(
                response(
                    body = commitArray(HEAD_SHA, "new head"),
                    etag = "\"new-etag\"",
                    hasNext = true,
                ),
            )
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), isNull()))
            .willReturn(response(body = commitArray(PAGE_ONE_SHA, "page one"), hasNext = false))

        val result = service.listCommits(GROUP_ID, MEMBER_ID, REPOSITORY_URL, BRANCH, 1, false)

        assertEquals(PAGE_ONE_SHA, result.commits.single().sha)
        val content = argumentCaptor<String>()
        verify(githubCacheStore).store(
            eq(cacheId()),
            eq(GithubCacheType.COMMITS),
            any(),
            content.capture(),
            eq("\"new-etag\""),
        )
        val savedPages = commitCacheSupport.decode(content.firstValue)
        assertEquals(null, savedPages[0])
        assertEquals(PAGE_ONE_SHA, savedPages[1]?.commits?.single()?.sha)
    }

    private fun commitPage(
        sha: String,
        message: String,
        hasNext: Boolean,
    ): CommitPage = CommitPage(hasNext, listOf(CommitSummary(sha, message, "tree-$sha")))

    private fun commitArray(
        sha: String,
        message: String,
    ) = objectMapper.readTree("""[{"sha":"$sha","commit":{"message":"$message","tree":{"sha":"tree-$sha"}}}]""")

    private fun response(
        statusCode: Int = 200,
        body: com.fasterxml.jackson.databind.JsonNode? = null,
        etag: String? = null,
        hasNext: Boolean = false,
    ) = GithubApiResponse(
        statusCode = statusCode,
        body = body,
        etag = etag,
        hasNextPage = hasNext,
        retryAfterSeconds = null,
        rateLimitRemaining = 4999,
        rateLimitResetEpochSeconds = null,
    )

    private fun cache(
        content: String,
        etag: String? = null,
    ) = GithubCache(
        id = cacheId(),
        type = GithubCacheType.COMMITS,
        requestUrl = "https://api.github.com/repos/sight/demo/commits",
        content = content,
        cachedAt = Instant.now(),
        etag = etag,
    )

    private fun cacheId(): String = repositorySupport.cacheId("commits", "sight/demo", BRANCH)

    private fun group() =
        Group(
            id = GROUP_ID,
            title = "테스트 그룹",
            description = null,
            category = GroupCategory.STUDY,
            interests = null,
            techStack = null,
            repositoryUrls = REPOSITORY_URL,
            allowJoin = true,
            visibility = GroupVisibility.PUBLIC,
            authorMemberId = MEMBER_ID,
            createdAt = Instant.parse("2025-01-01T00:00:00Z"),
        )

    companion object {
        private const val GROUP_ID = 101L
        private const val MEMBER_ID = 200L
        private const val REPOSITORY_URL = "https://github.com/sight/demo"
        private const val BRANCH = "feature/tree"
        private const val HEAD_SHA = "abcdef0123456789abcdef0123456789abcdef01"
        private const val OLD_HEAD_SHA = "1111111111111111111111111111111111111111"
        private const val PAGE_ONE_SHA = "2222222222222222222222222222222222222222"
    }
}
