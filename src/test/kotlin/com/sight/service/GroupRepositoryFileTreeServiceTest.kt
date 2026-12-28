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
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.given
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GroupRepositoryFileTreeServiceTest {
    private val objectMapper = jacksonObjectMapper()
    private val groupRepository = mock<GroupRepository>()
    private val githubCacheRepository = mock<GithubCacheRepository>()
    private val githubCacheStore = mock<GithubCacheStore>()
    private val githubApiFetcher = mock<GithubApiFetcher>()
    private val githubRepositorySupport = GithubRepositorySupport()
    private val githubCommitCacheSupport = GithubCommitCacheSupport(objectMapper)
    private lateinit var service: GroupRepositoryFileTreeService

    @BeforeEach
    fun setUp() {
        given(githubCacheStore.confirmUnchanged(any(), anyOrNull()))
            .willReturn(GithubCacheStoreResult.stored())
        service =
            GroupRepositoryFileTreeService(
                groupRepository = groupRepository,
                githubCacheRepository = githubCacheRepository,
                githubCacheStore = githubCacheStore,
                githubApiFetcher = githubApiFetcher,
                githubRepositorySupport = githubRepositorySupport,
                githubCommitCacheSupport = githubCommitCacheSupport,
                objectMapper = objectMapper,
            )
    }

    @Test
    fun `branch와 commitSha는 정확히 하나만 허용한다`() {
        assertFailsWith<BadRequestException> {
            service.getFileTree(
                groupId = GROUP_ID,
                requesterId = MEMBER_ID,
                repositoryUrl = REPOSITORY_URL,
                branch = "main",
                commitSha = COMMIT_SHA,
                refresh = false,
            )
        }
        assertFailsWith<BadRequestException> {
            service.getFileTree(
                groupId = GROUP_ID,
                requesterId = MEMBER_ID,
                repositoryUrl = REPOSITORY_URL,
                branch = null,
                commitSha = null,
                refresh = false,
            )
        }
        verify(githubApiFetcher, never()).get(any(), any(), any())
    }

    @Test
    fun `잘못된 커밋 SHA는 GitHub 조회 전에 거부한다`() {
        assertFailsWith<BadRequestException> {
            service.getFileTree(
                groupId = GROUP_ID,
                requesterId = MEMBER_ID,
                repositoryUrl = REPOSITORY_URL,
                branch = null,
                commitSha = "123456",
                refresh = false,
            )
        }
        verify(githubApiFetcher, never()).get(any(), any(), any())
    }

    @Test
    fun `등록된 저장소 브랜치의 끝 커밋 파일 트리를 반환한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        given(githubCacheRepository.findById(any())).willReturn(Optional.empty())
        given(githubApiFetcher.get(eq(MEMBER_ID), any(), isNull()))
            .willReturn(
                GithubApiResponse(
                    statusCode = 200,
                    body =
                        objectMapper.readTree(
                            """[{"sha":"$COMMIT_SHA","commit":{"message":"head","tree":{"sha":"root-tree"}}}]""",
                        ),
                    etag = "\"commits-etag\"",
                    hasNextPage = true,
                    retryAfterSeconds = null,
                    rateLimitRemaining = 4999,
                    rateLimitResetEpochSeconds = null,
                ),
                GithubApiResponse(
                    statusCode = 200,
                    body =
                        objectMapper.readTree(
                            """{
                                "truncated": true,
                                "tree": [
                                    {"path": "src/main.kt", "type": "blob"},
                                    {"path": "docs", "type": "tree"},
                                    {"path": "submodule", "type": "commit"}
                                ]
                            }""",
                        ),
                    etag = null,
                    hasNextPage = false,
                    retryAfterSeconds = null,
                    rateLimitRemaining = 4998,
                    rateLimitResetEpochSeconds = null,
                ),
            )

        val result =
            service.getFileTree(
                groupId = GROUP_ID,
                requesterId = MEMBER_ID,
                repositoryUrl = REPOSITORY_URL,
                branch = "feature/tree",
                commitSha = null,
                refresh = false,
            )

        assertEquals(COMMIT_SHA, result.commitSha)
        assertTrue(result.truncated)
        assertEquals(listOf("file", "dir"), result.entries.map { it.type })
        assertEquals(
            "https://raw.githubusercontent.com/sight/demo/$COMMIT_SHA/src/main.kt",
            result.entries.first().rawUrl,
        )

        val urls = argumentCaptor<String>()
        verify(githubApiFetcher, times(2)).get(eq(MEMBER_ID), urls.capture(), isNull())
        assertTrue(urls.firstValue.contains("sha=feature%2Ftree"), urls.firstValue)
        assertTrue(urls.secondValue.contains("/git/trees/root-tree?recursive=1"))
        verify(githubCacheStore, times(2)).store(any(), any(), any(), any(), anyOrNull(), anyOrNull())
    }

    @Test
    fun `그룹에 등록되지 않은 저장소는 외부 호출 전에 거부한다`() {
        given(groupRepository.findById(GROUP_ID))
            .willReturn(
                Optional.of(
                    group(repositoryUrls = "https://github.com/sight/other"),
                ),
            )

        assertFailsWith<BadRequestException> {
            service.getFileTree(
                groupId = GROUP_ID,
                requesterId = MEMBER_ID,
                repositoryUrl = REPOSITORY_URL,
                branch = "main",
                commitSha = null,
                refresh = false,
            )
        }
        verify(githubApiFetcher, never()).get(any(), any(), any())
    }

    @Test
    fun `refresh여도 커밋 SHA 파일 트리는 영구 캐시를 재사용한다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(group()))
        val result =
            GroupRepositoryFileTreeResult(
                commitSha = COMMIT_SHA,
                truncated = false,
                entries =
                    listOf(
                        GroupRepositoryFileTreeEntry(
                            "README.md",
                            "file",
                            RAW_FILE_URL,
                        ),
                    ),
            )
        val content = objectMapper.writeValueAsString(result)
        given(githubCacheRepository.findById(any()))
            .willReturn(
                Optional.of(
                    GithubCache(
                        id = treeCacheId(),
                        type = GithubCacheType.FILE_TREE,
                        requestUrl = "https://api.github.com/repos/sight/demo/git/trees/root-tree?recursive=1",
                        content = content,
                        cachedAt = Instant.parse("2025-01-01T00:00:00Z"),
                    ),
                ),
            )

        assertEquals(
            result,
            service.getFileTree(
                groupId = GROUP_ID,
                requesterId = MEMBER_ID,
                repositoryUrl = REPOSITORY_URL,
                branch = null,
                commitSha = COMMIT_SHA,
                refresh = true,
            ),
        )
        verify(githubApiFetcher).checkRefreshLimit("sight/demo")
        verify(githubApiFetcher, never()).get(any(), any(), any())
    }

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

    private fun treeCacheId(): String {
        val key = listOf("tree", "sight/demo", COMMIT_SHA).joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val GROUP_ID = 101L
        private const val MEMBER_ID = 200L
        private const val REPOSITORY_URL = "https://github.com/sight/demo"
        private const val COMMIT_SHA = "abcdef0123456789abcdef0123456789abcdef01"
        private const val RAW_FILE_URL = "https://raw.githubusercontent.com/sight/demo/$COMMIT_SHA/README.md"
    }
}
