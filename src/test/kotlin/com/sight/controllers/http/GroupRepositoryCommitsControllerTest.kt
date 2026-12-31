package com.sight.controllers.http

import com.sight.core.auth.AuthAspect
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.groupauth.GroupAuthAspect
import com.sight.core.groupauth.GroupAuthorizationService
import com.sight.core.groupauth.GroupVisibility
import com.sight.domain.group.testGroup
import com.sight.repository.GroupAuthorizationRepository
import com.sight.repository.GroupMemberRepository
import com.sight.repository.GroupRepository
import com.sight.service.GroupRepositoryCommit
import com.sight.service.GroupRepositoryCommitsResult
import com.sight.service.GroupRepositoryCommitsService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.given
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.context.annotation.EnableAspectJAutoProxy
import org.springframework.context.annotation.Import
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.Optional

@WebMvcTest(
    GroupRepositoryCommitsController::class,
    excludeAutoConfiguration = [SecurityAutoConfiguration::class],
)
@Import(AuthAspect::class, GroupAuthAspect::class, GroupAuthorizationService::class)
@EnableAspectJAutoProxy
class GroupRepositoryCommitsControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var groupRepositoryCommitsService: GroupRepositoryCommitsService

    @MockBean
    private lateinit var groupRepository: GroupRepository

    @MockBean
    private lateinit var groupMemberRepository: GroupMemberRepository

    @MockBean
    private lateinit var groupAuthorizationRepository: GroupAuthorizationRepository

    @AfterEach
    fun tearDown() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `커밋 목록은 요청 페이지와 커밋 원문을 200으로 반환한다`() {
        givenGroup()
        given(
            groupRepositoryCommitsService.listCommits(
                groupId = GROUP_ID,
                requesterId = MEMBER_ID,
                repositoryUrl = REPOSITORY_URL,
                branch = BRANCH,
                page = 1,
                refresh = true,
            ),
        ).willReturn(
            GroupRepositoryCommitsResult(
                page = 1,
                receivedCount = 1,
                hasMore = false,
                commits =
                    listOf(
                        GroupRepositoryCommit(
                            sha = COMMIT_SHA,
                            message = "첫 줄\n<div>일반 텍스트</div>",
                        ),
                    ),
            ),
        )
        authenticate()

        mockMvc
            .perform(
                get("/groups/$GROUP_ID/repository/commits")
                    .queryParam("url", REPOSITORY_URL)
                    .queryParam("branch", BRANCH)
                    .queryParam("page", "1")
                    .queryParam("refresh", "true"),
            )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.page").value(1))
            .andExpect(jsonPath("$.receivedCount").value(1))
            .andExpect(jsonPath("$.hasMore").value(false))
            .andExpect(jsonPath("$.commits[0].sha").value(COMMIT_SHA))
            .andExpect(jsonPath("$.commits[0].message").value("첫 줄\n<div>일반 텍스트</div>"))

        verify(groupRepositoryCommitsService).listCommits(
            groupId = GROUP_ID,
            requesterId = MEMBER_ID,
            repositoryUrl = REPOSITORY_URL,
            branch = BRANCH,
            page = 1,
            refresh = true,
        )
    }

    @Test
    fun `필수 쿼리와 refresh 형식이 올바르지 않으면 400을 반환한다`() {
        givenGroup()
        authenticate()

        mockMvc
            .perform(get("/groups/$GROUP_ID/repository/commits").queryParam("branch", BRANCH))
            .andExpect(status().isBadRequest)
        mockMvc
            .perform(get("/groups/$GROUP_ID/repository/commits").queryParam("url", REPOSITORY_URL))
            .andExpect(status().isBadRequest)
        mockMvc
            .perform(
                get("/groups/$GROUP_ID/repository/commits")
                    .queryParam("url", REPOSITORY_URL)
                    .queryParam("branch", BRANCH)
                    .queryParam("refresh", "TRUE"),
            )
            .andExpect(status().isBadRequest)
        mockMvc
            .perform(
                get("/groups/$GROUP_ID/repository/commits")
                    .queryParam("url", REPOSITORY_URL)
                    .queryParam("branch", BRANCH)
                    .queryParam("page", "-1"),
            )
            .andExpect(status().isBadRequest)
    }

    private fun givenGroup() {
        given(groupRepository.findById(GROUP_ID))
            .willReturn(Optional.of(testGroup(id = GROUP_ID, leaderMemberId = MEMBER_ID, visibility = GroupVisibility.PUBLIC)))
        given(groupMemberRepository.existsByGroupIdAndMemberId(GROUP_ID, MEMBER_ID)).willReturn(true)
    }

    private fun authenticate() {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(
                Requester(userId = MEMBER_ID, role = UserRole.USER),
                null,
                listOf(SimpleGrantedAuthority("ROLE_USER")),
            )
    }

    companion object {
        private const val GROUP_ID = 1L
        private const val MEMBER_ID = 2L
        private const val REPOSITORY_URL = "https://github.com/sight/demo"
        private const val BRANCH = "feature/tree"
        private const val COMMIT_SHA = "abcdef0123456789abcdef0123456789abcdef01"
    }
}
