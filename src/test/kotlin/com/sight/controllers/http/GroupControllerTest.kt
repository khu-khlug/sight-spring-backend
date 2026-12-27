package com.sight.controllers.http

import com.sight.core.auth.AuthAspect
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.exception.BadRequestException
import com.sight.core.groupauth.GroupAuthAspect
import com.sight.core.groupauth.GroupAuthorizationService
import com.sight.core.groupauth.GroupVisibility
import com.sight.domain.group.GroupCategory
import com.sight.domain.group.GroupDiscordChannel
import com.sight.domain.group.GroupStatus
import com.sight.domain.group.testGroup
import com.sight.repository.GroupAuthorizationRepository
import com.sight.repository.GroupMemberRepository
import com.sight.repository.GroupRepository
import com.sight.service.GroupDiscordChannelService
import com.sight.service.GroupInfoResult
import com.sight.service.GroupInfoService
import com.sight.service.GroupMatchingService
import com.sight.service.GroupRequesterRole
import com.sight.service.GroupService
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.willThrow
import org.mockito.kotlin.given
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.context.annotation.EnableAspectJAutoProxy
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDateTime
import java.util.Optional

@WebMvcTest(
    com.sight.controllers.http.GroupController::class,
    excludeAutoConfiguration = [SecurityAutoConfiguration::class],
)
@Import(AuthAspect::class, GroupAuthAspect::class, GroupAuthorizationService::class)
@EnableAspectJAutoProxy
class GroupControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var groupDiscordChannelService: GroupDiscordChannelService

    @MockBean
    private lateinit var groupMatchingService: GroupMatchingService

    @MockBean
    private lateinit var groupService: GroupService

    @MockBean
    private lateinit var groupInfoService: GroupInfoService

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
    fun `디스코드 채널은 그룹장만 만들 수 있다`() {
        givenGroup(GroupVisibility.MEMBER_ONLY)
        given(groupDiscordChannelService.createDiscordChannel(GROUP_ID, LEADER_ID)).willReturn(
            GroupDiscordChannel(
                id = "channel-1",
                groupId = GROUP_ID,
                discordChannelId = "1234567890",
                createdAt = LocalDateTime.of(2026, 1, 1, 0, 0),
                updatedAt = LocalDateTime.of(2026, 1, 1, 0, 0),
            ),
        )

        authenticate(MEMBER_ID, UserRole.USER)
        mockMvc.perform(post("/groups/$GROUP_ID/discord-channel")).andExpect(status().isForbidden)

        authenticate(MANAGER_ID, UserRole.MANAGER)
        mockMvc.perform(post("/groups/$GROUP_ID/discord-channel")).andExpect(status().isForbidden)

        authenticate(LEADER_ID, UserRole.USER)
        mockMvc.perform(post("/groups/$GROUP_ID/discord-channel")).andExpect(status().isOk)
    }

    @Test
    fun `북마크는 그룹을 열람할 수 있는 회원만 추가하고 취소할 수 있다`() {
        givenGroup(GroupVisibility.PRIVATE)

        authenticate(OUTSIDER_ID, UserRole.USER)
        mockMvc.perform(post("/groups/$GROUP_ID/bookmark")).andExpect(status().isForbidden)
        mockMvc.perform(delete("/groups/$GROUP_ID/bookmark")).andExpect(status().isForbidden)

        authenticate(MEMBER_ID, UserRole.USER)
        mockMvc.perform(post("/groups/$GROUP_ID/bookmark")).andExpect(status().isCreated)
        mockMvc.perform(delete("/groups/$GROUP_ID/bookmark")).andExpect(status().isNoContent)
    }

    @Test
    fun `포트폴리오는 그룹장만 발행하고 취소할 수 있다`() {
        givenGroup(GroupVisibility.MEMBER_ONLY)

        authenticate(MEMBER_ID, UserRole.USER)
        mockMvc.perform(post("/groups/$GROUP_ID/portfolio")).andExpect(status().isForbidden)
        mockMvc.perform(delete("/groups/$GROUP_ID/portfolio")).andExpect(status().isForbidden)

        authenticate(MANAGER_ID, UserRole.MANAGER)
        mockMvc.perform(post("/groups/$GROUP_ID/portfolio")).andExpect(status().isForbidden)
        mockMvc.perform(delete("/groups/$GROUP_ID/portfolio")).andExpect(status().isForbidden)

        authenticate(LEADER_ID, UserRole.USER)
        mockMvc.perform(post("/groups/$GROUP_ID/portfolio")).andExpect(status().isOk)
        mockMvc.perform(delete("/groups/$GROUP_ID/portfolio")).andExpect(status().isNoContent)
    }

    @Test
    fun `그룹 정보는 그룹을 열람할 수 있는 회원만 조회할 수 있다`() {
        givenGroup(GroupVisibility.PRIVATE)
        given(groupInfoService.getGroupInfoById(GROUP_ID, MEMBER_ID)).willReturn(groupInfoResult(GROUP_ID))

        authenticate(OUTSIDER_ID, UserRole.USER)
        mockMvc.perform(get("/groups/$GROUP_ID/info")).andExpect(status().isForbidden)

        authenticate(MEMBER_ID, UserRole.USER)
        mockMvc.perform(get("/groups/$GROUP_ID/info")).andExpect(status().isOk)
    }

    @Test
    fun `그룹 정보의 그룹 아이디는 10진 문자열, 시각은 UTC Z 형식이고 특수 조직은 null이다`() {
        val groupId = 906558544281600001L
        given(groupRepository.findById(groupId))
            .willReturn(Optional.of(testGroup(id = groupId, leaderMemberId = LEADER_ID, visibility = GroupVisibility.PUBLIC)))
        given(groupInfoService.getGroupInfoById(groupId, MEMBER_ID)).willReturn(groupInfoResult(groupId))

        authenticate(MEMBER_ID, UserRole.USER)
        mockMvc
            .perform(get("/groups/$groupId/info"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value("906558544281600001"))
            .andExpect(jsonPath("$.createdAt").value("2026-03-02T00:00:00Z"))
            .andExpect(jsonPath("$.lastActivityAt").value("2026-09-20T09:00:00Z"))
            .andExpect(jsonPath("$.specialOrganization").value(nullValue()))
    }

    @Test
    fun `그룹장은 성공 또는 실패 결과로 그룹을 종료할 수 있다`() {
        givenGroupWithNewLeader()

        authenticate(NEW_LEADER_ID, UserRole.USER)
        mockMvc.perform(endGroupRequest("""{"status":"SUCCESS"}""")).andExpect(status().isNoContent)
        mockMvc.perform(endGroupRequest("""{"status":"FAIL"}""")).andExpect(status().isNoContent)

        verify(groupService).endGroup(groupId = GROUP_ID, requesterId = NEW_LEADER_ID, result = GroupStatus.SUCCESS)
        verify(groupService).endGroup(groupId = GROUP_ID, requesterId = NEW_LEADER_ID, result = GroupStatus.FAIL)
    }

    @Test
    fun `운영진은 그룹장이 아니어도 그룹을 종료할 수 있다`() {
        givenGroupWithNewLeader()

        authenticate(MANAGER_ID, UserRole.MANAGER)
        mockMvc.perform(endGroupRequest("""{"status":"SUCCESS"}""")).andExpect(status().isNoContent)

        verify(groupService).endGroup(groupId = GROUP_ID, requesterId = MANAGER_ID, result = GroupStatus.SUCCESS)
    }

    @Test
    fun `그룹장도 운영진도 아니면 그룹을 종료할 수 없다`() {
        givenGroupWithNewLeader()

        authenticate(MEMBER_ID, UserRole.USER)
        mockMvc.perform(endGroupRequest("""{"status":"SUCCESS"}""")).andExpect(status().isForbidden)

        authenticate(OUTSIDER_ID, UserRole.USER)
        mockMvc.perform(endGroupRequest("""{"status":"SUCCESS"}""")).andExpect(status().isForbidden)

        verifyNoInteractions(groupService)
    }

    @Test
    fun `그룹장을 위임한 그룹 생성자는 그룹을 종료할 수 없다`() {
        givenGroupWithNewLeader()

        authenticate(CREATOR_ID, UserRole.USER)
        mockMvc.perform(endGroupRequest("""{"status":"SUCCESS"}""")).andExpect(status().isForbidden)

        verifyNoInteractions(groupService)
    }

    @Test
    fun `시스템 역할은 그룹장 아이디여도 그룹을 종료할 수 없다`() {
        givenGroupWithNewLeader()

        authenticate(NEW_LEADER_ID, UserRole.SYSTEM)
        mockMvc.perform(endGroupRequest("""{"status":"SUCCESS"}""")).andExpect(status().isForbidden)

        verifyNoInteractions(groupService)
    }

    @Test
    fun `인증되지 않으면 그룹을 종료할 수 없다`() {
        givenGroupWithNewLeader()
        SecurityContextHolder.getContext().authentication =
            AnonymousAuthenticationToken(
                "anonymous-key",
                "anonymousUser",
                listOf(SimpleGrantedAuthority("ROLE_ANONYMOUS")),
            )

        mockMvc.perform(endGroupRequest("""{"status":"SUCCESS"}""")).andExpect(status().isUnauthorized)

        verifyNoInteractions(groupService)
    }

    @Test
    fun `그룹이 없으면 그룹을 종료할 수 없다`() {
        given(groupRepository.findById(GROUP_ID)).willReturn(Optional.empty())

        authenticate(NEW_LEADER_ID, UserRole.USER)
        mockMvc
            .perform(endGroupRequest("""{"status":"SUCCESS"}"""))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.message").value("그룹을 찾을 수 없습니다."))

        verifyNoInteractions(groupService)
    }

    @Test
    fun `종료 상태가 없으면 그룹을 종료할 수 없다`() {
        givenGroupWithNewLeader()

        authenticate(NEW_LEADER_ID, UserRole.USER)
        listOf("""{}""", """{"status":null}""").forEach { body ->
            mockMvc
                .perform(endGroupRequest(body))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.data.errors[0]").value("status: 종료 상태는 필수입니다"))
        }

        verifyNoInteractions(groupService)
    }

    @Test
    fun `종료 상태가 알 수 없는 값이거나 요청 바디가 없으면 그룹을 종료할 수 없다`() {
        givenGroupWithNewLeader()

        authenticate(NEW_LEADER_ID, UserRole.USER)
        listOf(
            """{"status":"DONE"}""",
            """{"status":"success"}""",
            """{"status":" SUCCESS"}""",
            """{"status":true}""",
            "",
        ).forEach { body ->
            mockMvc.perform(endGroupRequest(body)).andExpect(status().isBadRequest)
        }

        verifyNoInteractions(groupService)
    }

    @Test
    fun `종료 상태를 숫자로 보내면 그룹을 종료할 수 없다`() {
        givenGroupWithNewLeader()

        authenticate(NEW_LEADER_ID, UserRole.USER)
        listOf("""{"status":2}""", """{"status":3}""", """{"status":"2"}""", """{"status":"3"}""").forEach { body ->
            mockMvc.perform(endGroupRequest(body)).andExpect(status().isBadRequest)
        }

        verifyNoInteractions(groupService)
    }

    @Test
    fun `그룹 아이디가 0이거나 음수면 그룹을 종료할 수 없다`() {
        listOf(MANAGER_ID to UserRole.MANAGER, NEW_LEADER_ID to UserRole.USER).forEach { (userId, role) ->
            authenticate(userId, role)
            listOf("0", "-1").forEach { groupId ->
                mockMvc
                    .perform(endGroupRequest("""{"status":"SUCCESS"}""", groupId))
                    .andExpect(status().isBadRequest)
                    .andExpect(jsonPath("$.data.errors[0]").value("groupId: 그룹 아이디는 양의 정수여야 합니다"))
            }
        }

        verifyNoInteractions(groupService, groupRepository)
    }

    @Test
    fun `그룹 아이디가 정수가 아니거나 Long 범위를 넘으면 그룹을 종료할 수 없다`() {
        authenticate(MANAGER_ID, UserRole.MANAGER)
        listOf("abc", "1.5", "9223372036854775808").forEach { groupId ->
            mockMvc.perform(endGroupRequest("""{"status":"SUCCESS"}""", groupId)).andExpect(status().isBadRequest)
        }

        verifyNoInteractions(groupService, groupRepository)
    }

    @Test
    fun `종료 결과가 아닌 상태는 서비스에 그대로 전달하고 서비스가 거부하면 400을 반환한다`() {
        givenGroupWithNewLeader()
        willThrow(BadRequestException("종료 상태는 성공 또는 실패여야 합니다."))
            .given(groupService)
            .endGroup(GROUP_ID, NEW_LEADER_ID, GroupStatus.PROGRESS)

        authenticate(NEW_LEADER_ID, UserRole.USER)
        mockMvc
            .perform(endGroupRequest("""{"status":"PROGRESS"}"""))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("종료 상태는 성공 또는 실패여야 합니다."))

        verify(groupService).endGroup(GROUP_ID, NEW_LEADER_ID, GroupStatus.PROGRESS)
    }

    private fun groupInfoResult(id: Long): GroupInfoResult =
        GroupInfoResult(
            id = id,
            title = "테스트 그룹",
            description = null,
            category = GroupCategory.STUDY,
            status = GroupStatus.PROGRESS,
            requesterRole = GroupRequesterRole.MEMBER,
            isBookmarked = false,
            isInChatRoom = false,
            interests = null,
            techStack = null,
            repositoryUrls = null,
            memberCount = 1,
            listCount = 0,
            cardCount = 0,
            recordCount = 0,
            createdAt = Instant.parse("2026-03-02T00:00:00Z"),
            lastActivityAt = Instant.parse("2026-09-20T09:00:00Z"),
            allowJoin = true,
            visibility = GroupVisibility.PUBLIC,
            isPortfolioPublished = false,
            portfolioListCount = 0,
            portfolioCardCount = 0,
            seminarCount = 0,
            reportCount = 0,
            hasChatRoom = false,
            chatRoomUrl = null,
        )

    private fun givenGroup(visibility: GroupVisibility) {
        given(groupRepository.findById(GROUP_ID))
            .willReturn(Optional.of(testGroup(id = GROUP_ID, leaderMemberId = LEADER_ID, visibility = visibility)))
        given(groupMemberRepository.existsByGroupIdAndMemberId(GROUP_ID, MEMBER_ID)).willReturn(true)
    }

    // 생성자가 다른 회원에게 그룹장을 위임한 그룹. 그룹 아이디, 생성자, 현재 그룹장의 아이디가 모두 다르다.
    private fun givenGroupWithNewLeader() {
        given(groupRepository.findById(GROUP_ID))
            .willReturn(Optional.of(testGroup(id = GROUP_ID, authorMemberId = CREATOR_ID, leaderMemberId = NEW_LEADER_ID)))
        given(groupMemberRepository.existsByGroupIdAndMemberId(GROUP_ID, CREATOR_ID)).willReturn(true)
        given(groupMemberRepository.existsByGroupIdAndMemberId(GROUP_ID, MEMBER_ID)).willReturn(true)
    }

    private fun endGroupRequest(
        body: String,
        groupId: String = GROUP_ID.toString(),
    ): MockHttpServletRequestBuilder =
        put("/groups/$groupId/status/end")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)

    private fun authenticate(
        userId: Long,
        role: UserRole,
    ) {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(
                Requester(userId = userId, role = role),
                null,
                listOf(SimpleGrantedAuthority("ROLE_${role.name}")),
            )
    }

    companion object {
        private const val GROUP_ID = 1L
        private const val LEADER_ID = 1L
        private const val MEMBER_ID = 2L
        private const val OUTSIDER_ID = 3L
        private const val MANAGER_ID = 9L
        private const val NEW_LEADER_ID = 10L
        private const val CREATOR_ID = 20L
    }
}
