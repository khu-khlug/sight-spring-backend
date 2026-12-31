package com.sight.controllers.http

import com.sight.core.auth.AuthAspect
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.groupauth.GroupAuthAspect
import com.sight.core.groupauth.GroupAuthorizationService
import com.sight.domain.group.Group
import com.sight.domain.group.GroupInterest
import com.sight.domain.group.GroupStatus
import com.sight.domain.group.testGroup
import com.sight.repository.GroupAuthorizationRepository
import com.sight.repository.GroupBookmarkRepository
import com.sight.repository.GroupMemberRepository
import com.sight.repository.GroupRepository
import com.sight.service.GroupDiscordChannelService
import com.sight.service.GroupInfoService
import com.sight.service.GroupLogService
import com.sight.service.GroupMatchingService
import com.sight.service.GroupService
import com.sight.service.IntegerIdService
import com.sight.service.NotificationService
import com.sight.service.PointService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.given
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.context.annotation.EnableAspectJAutoProxy
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertNull

// 실제 GroupService와 그룹 도메인을 연결해 그룹 정보 변경 요청의 도메인 검증이 HTTP 응답(400)까지 이어지는지 확인한다.
@WebMvcTest(
    com.sight.controllers.http.GroupController::class,
    excludeAutoConfiguration = [SecurityAutoConfiguration::class],
)
@Import(
    AuthAspect::class,
    GroupAuthAspect::class,
    GroupAuthorizationService::class,
    GroupService::class,
)
@EnableAspectJAutoProxy
class GroupUpdateRequestValidationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var groupDiscordChannelService: GroupDiscordChannelService

    @MockBean
    private lateinit var groupMatchingService: GroupMatchingService

    @MockBean
    private lateinit var groupInfoService: GroupInfoService

    @MockBean
    private lateinit var integerIdService: IntegerIdService

    @MockBean
    private lateinit var groupRepository: GroupRepository

    @MockBean
    private lateinit var groupBookmarkRepository: GroupBookmarkRepository

    @MockBean
    private lateinit var groupMemberRepository: GroupMemberRepository

    @MockBean
    private lateinit var pointService: PointService

    @MockBean
    private lateinit var notificationService: NotificationService

    @MockBean
    private lateinit var groupLogService: GroupLogService

    @MockBean
    private lateinit var groupAuthorizationRepository: GroupAuthorizationRepository

    @AfterEach
    fun tearDown() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `관심 분야에 null 항목이 있으면 그룹 정보를 바꾸지 않고 400을 반환한다`() {
        val group = givenGroup()

        authenticate(LEADER_ID)
        listOf("""["WEB_APP_SERVICE",null]""", "[null]").forEach { interests ->
            mockMvc
                .perform(updateGroupRequest(interests))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.message").value("관심 분야에 빈 값이 있습니다."))
        }

        assertEquals("기존 그룹", group.title)
        assertNull(group.interests)
        verifyNoInteractions(groupLogService, notificationService)
    }

    @Test
    fun `관심 분야가 모두 값이면 그룹 정보를 바꾸고 204를 반환한다`() {
        val group = givenGroup()

        authenticate(LEADER_ID)
        mockMvc.perform(updateGroupRequest("""["WEB_APP_SERVICE"]""")).andExpect(status().isNoContent)

        assertEquals("새 그룹", group.title)
        assertEquals(listOf(GroupInterest.WEB_APP_SERVICE), group.interests)
    }

    @Test
    fun `중단되거나 종료된 그룹의 정보를 바꾸려 하면 400을 반환한다`() {
        listOf(GroupStatus.STOP, GroupStatus.SUCCESS, GroupStatus.FAIL).forEach { groupStatus ->
            val group = givenGroup(groupStatus)

            authenticate(LEADER_ID)
            mockMvc
                .perform(updateGroupRequest("""["WEB_APP_SERVICE"]"""))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.message").value("진행 중인 그룹만 정보를 변경할 수 있습니다."))

            assertEquals("기존 그룹", group.title)
            assertEquals(groupStatus, group.status)
        }

        verifyNoInteractions(groupLogService, notificationService)
    }

    private fun givenGroup(groupStatus: GroupStatus = GroupStatus.PROGRESS): Group =
        testGroup(id = GROUP_ID, title = "기존 그룹", leaderMemberId = LEADER_ID, status = groupStatus).also {
            given(groupRepository.findById(GROUP_ID)).willReturn(Optional.of(it))
            given(groupRepository.findLockedById(GROUP_ID)).willReturn(it)
        }

    private fun updateGroupRequest(interests: String): MockHttpServletRequestBuilder =
        put("/groups/$GROUP_ID")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
                {"title":"새 그룹","description":null,"category":"STUDY","interests":$interests,
                "techStack":null,"repositoryUrls":null,"allowJoin":true,"visibility":"PUBLIC"}
                """.trimIndent(),
            )

    private fun authenticate(userId: Long) {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(
                Requester(userId = userId, role = UserRole.USER),
                null,
                listOf(SimpleGrantedAuthority("ROLE_USER")),
            )
    }

    companion object {
        private const val GROUP_ID = 1L
        private const val LEADER_ID = 10L
    }
}
