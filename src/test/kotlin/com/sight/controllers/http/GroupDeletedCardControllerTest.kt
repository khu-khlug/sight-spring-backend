package com.sight.controllers.http

import com.sight.core.auth.AuthAspect
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.groupauth.GroupAuthAspect
import com.sight.core.groupauth.GroupAuthorizationService
import com.sight.domain.group.testGroup
import com.sight.repository.GroupAuthorizationRepository
import com.sight.repository.GroupMemberRepository
import com.sight.repository.GroupRepository
import com.sight.service.DeletedCardListItem
import com.sight.service.DeletedCardListResult
import com.sight.service.GroupDeletedCardService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.Optional

@WebMvcTest(
    controllers = [com.sight.controllers.http.GroupDeletedCardController::class],
    excludeAutoConfiguration = [SecurityAutoConfiguration::class],
)
@Import(AuthAspect::class, GroupAuthAspect::class, GroupAuthorizationService::class)
@EnableAspectJAutoProxy
class GroupDeletedCardControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var deletedCards: GroupDeletedCardService

    @MockBean
    private lateinit var groups: GroupRepository

    @MockBean
    private lateinit var members: GroupMemberRepository

    @MockBean
    private lateinit var authorizationRepository: GroupAuthorizationRepository

    @BeforeEach
    fun setUp() {
        given(groups.findById(GROUP_ID)).willReturn(Optional.of(testGroup(id = GROUP_ID, leaderMemberId = LEADER_ID)))
        given(members.existsByGroupIdAndMemberId(GROUP_ID, MEMBER_ID)).willReturn(true)
    }

    @AfterEach
    fun tearDown() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `그룹원이 아니면 운영진이라도 삭제된 카드 API를 호출할 수 없다`() {
        listOf(UserRole.USER, UserRole.MANAGER).forEach { role ->
            authenticate(OUTSIDER_ID, role)
            requests().forEach { assertEquals(403, status(it), it.toString()) }
        }

        verifyNoInteractions(deletedCards)
    }

    @Test
    fun `인증되지 않으면 삭제된 카드 API를 호출할 수 없다`() {
        SecurityContextHolder.getContext().authentication =
            AnonymousAuthenticationToken("anonymous-key", "anonymousUser", listOf(SimpleGrantedAuthority("ROLE_ANONYMOUS")))

        requests().forEach { assertEquals(401, status(it)) }

        verifyNoInteractions(deletedCards)
    }

    @Test
    fun `그룹이 없으면 삭제된 카드 API는 404다`() {
        given(groups.findById(GROUP_ID)).willReturn(Optional.empty())
        authenticate(MEMBER_ID, UserRole.USER)

        requests().forEach { assertEquals(404, status(it)) }

        verifyNoInteractions(deletedCards)
    }

    @Test
    fun `삭제된 카드 목록은 아이디를 문자열로 시각을 UTC로 반환한다`() {
        authenticate(MEMBER_ID, UserRole.USER)
        given(deletedCards.listDeletedCards(GROUP_ID, 1)).willReturn(
            DeletedCardListResult(
                page = 1,
                totalCount = 21,
                receivedCount = 1,
                cards =
                    listOf(
                        DeletedCardListItem(
                            id = 1234567890123456789L,
                            title = "삭제된 카드",
                            authorName = "홍길동",
                            recordCount = 2,
                            createdAt = Instant.parse("2026-01-01T00:00:00Z"),
                            deletedAt = Instant.parse("2026-02-01T00:00:00Z"),
                        ),
                    ),
            ),
        )

        mockMvc.perform(get("/groups/$GROUP_ID/deleted-cards?page=1"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.page").value(1))
            .andExpect(jsonPath("$.totalCount").value(21))
            .andExpect(jsonPath("$.receivedCount").value(1))
            .andExpect(jsonPath("$.cards[0].id").value("1234567890123456789"))
            .andExpect(jsonPath("$.cards[0].authorName").value("홍길동"))
            .andExpect(jsonPath("$.cards[0].recordCount").value(2))
            .andExpect(jsonPath("$.cards[0].createdAt").value("2026-01-01T00:00:00Z"))
            .andExpect(jsonPath("$.cards[0].deletedAt").value("2026-02-01T00:00:00Z"))
    }

    @Test
    fun `page를 생략하면 0페이지를 조회한다`() {
        authenticate(MEMBER_ID, UserRole.USER)
        given(deletedCards.listDeletedCards(GROUP_ID, 0)).willReturn(DeletedCardListResult(0, 0, 0, emptyList()))

        mockMvc.perform(get("/groups/$GROUP_ID/deleted-cards")).andExpect(status().isOk)

        verify(deletedCards).listDeletedCards(GROUP_ID, 0)
    }

    @Test
    fun `page가 음수·소수·숫자가 아니면 400이다`() {
        authenticate(MEMBER_ID, UserRole.USER)

        listOf("-1", "1.5", "abc").forEach { page ->
            assertEquals(400, status(get("/groups/$GROUP_ID/deleted-cards?page=$page")), page)
        }

        verifyNoInteractions(deletedCards)
    }

    @Test
    fun `복구는 targetListId를 숫자로 바꿔 서비스에 전달하고 204로 응답한다`() {
        authenticate(MEMBER_ID, UserRole.USER)

        mockMvc.perform(restoreRequest("""{"targetListId":"6"}""")).andExpect(status().isNoContent)

        verify(deletedCards).restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, 6L)
    }

    @Test
    fun `복구의 targetListId가 없거나 형식이 틀리면 400이다`() {
        authenticate(MEMBER_ID, UserRole.USER)

        listOf(
            """{}""",
            """{"targetListId":6}""",
            """{"targetListId":null}""",
            """{"targetListId":"0"}""",
            """{"targetListId":"-1"}""",
            """{"targetListId":"abc"}""",
        ).forEach { body -> assertEquals(400, status(restoreRequest(body)), body) }

        verifyNoInteractions(deletedCards)
    }

    @Test
    fun `카드 아이디가 양의 정수가 아니면 복구는 400이다`() {
        authenticate(MEMBER_ID, UserRole.USER)

        listOf("0", "-1").forEach { cardId ->
            val request =
                post("/groups/$GROUP_ID/deleted-cards/$cardId/restore")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"targetListId":"6"}""")
            assertEquals(400, status(request), cardId)
        }

        verifyNoInteractions(deletedCards)
    }

    private fun requests(): List<MockHttpServletRequestBuilder> =
        listOf(get("/groups/$GROUP_ID/deleted-cards"), restoreRequest("""{"targetListId":"6"}"""))

    private fun restoreRequest(body: String) =
        post("/groups/$GROUP_ID/deleted-cards/$CARD_ID/restore").contentType(MediaType.APPLICATION_JSON).content(body)

    private fun status(request: MockHttpServletRequestBuilder): Int = mockMvc.perform(request).andReturn().response.status

    private fun authenticate(
        memberId: Long,
        role: UserRole,
    ) {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(
                Requester(userId = memberId, role = role),
                null,
                listOf(SimpleGrantedAuthority("ROLE_${role.name}")),
            )
    }

    companion object {
        private const val GROUP_ID = 1L
        private const val CARD_ID = 3L
        private const val LEADER_ID = 1L
        private const val MEMBER_ID = 2L
        private const val OUTSIDER_ID = 9L
    }
}
