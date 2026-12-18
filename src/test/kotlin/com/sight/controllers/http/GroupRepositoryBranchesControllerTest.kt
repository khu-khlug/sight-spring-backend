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
import com.sight.service.GroupRepositoryBranch
import com.sight.service.GroupRepositoryBranchesResult
import com.sight.service.GroupRepositoryBranchesService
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
    GroupRepositoryBranchesController::class,
    excludeAutoConfiguration = [SecurityAutoConfiguration::class],
)
@Import(AuthAspect::class, GroupAuthAspect::class, GroupAuthorizationService::class)
@EnableAspectJAutoProxy
class GroupRepositoryBranchesControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var groupRepositoryBranchesService: GroupRepositoryBranchesService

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
    fun `브랜치 목록은 이름과 기본 브랜치 여부를 200으로 반환한다`() {
        givenGroup()
        given(
            groupRepositoryBranchesService.listBranches(
                groupId = GROUP_ID,
                requesterId = MEMBER_ID,
                repositoryUrl = REPOSITORY_URL,
                refresh = true,
            ),
        ).willReturn(
            GroupRepositoryBranchesResult(
                branches =
                    listOf(
                        GroupRepositoryBranch("main", true),
                        GroupRepositoryBranch("dev", false),
                    ),
            ),
        )
        authenticate()

        mockMvc
            .perform(
                get("/groups/$GROUP_ID/repository/branches")
                    .queryParam("url", REPOSITORY_URL)
                    .queryParam("refresh", "true"),
            )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.branches[0].name").value("main"))
            .andExpect(jsonPath("$.branches[0].isDefault").value(true))
            .andExpect(jsonPath("$.branches[1].name").value("dev"))
            .andExpect(jsonPath("$.branches[1].isDefault").value(false))

        verify(groupRepositoryBranchesService).listBranches(
            groupId = GROUP_ID,
            requesterId = MEMBER_ID,
            repositoryUrl = REPOSITORY_URL,
            refresh = true,
        )
    }

    @Test
    fun `필수 url과 refresh 형식이 올바르지 않으면 400을 반환한다`() {
        givenGroup()
        authenticate()

        mockMvc
            .perform(get("/groups/$GROUP_ID/repository/branches"))
            .andExpect(status().isBadRequest)
        mockMvc
            .perform(
                get("/groups/$GROUP_ID/repository/branches")
                    .queryParam("url", REPOSITORY_URL)
                    .queryParam("refresh", "TRUE"),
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
    }
}
