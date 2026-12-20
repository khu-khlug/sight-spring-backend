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
import com.sight.service.GroupCardCoverService
import com.sight.service.UploadLinkResult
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.Optional

@WebMvcTest(
    controllers = [com.sight.controllers.http.GroupCardCoverController::class],
    excludeAutoConfiguration = [SecurityAutoConfiguration::class],
)
@Import(AuthAspect::class, GroupAuthAspect::class, GroupAuthorizationService::class)
@EnableAspectJAutoProxy
class GroupCardCoverControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var covers: GroupCardCoverService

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
    fun `그룹원이 아니면 운영진이라도 커버 API를 호출할 수 없다`() {
        listOf(UserRole.USER, UserRole.MANAGER).forEach { role ->
            authenticate(OUTSIDER_ID, role)
            requests().forEach { assertEquals(403, status(it), it.toString()) }
        }

        verifyNoInteractions(covers)
    }

    @Test
    fun `인증되지 않으면 커버 API를 호출할 수 없다`() {
        SecurityContextHolder.getContext().authentication =
            AnonymousAuthenticationToken("anonymous-key", "anonymousUser", listOf(SimpleGrantedAuthority("ROLE_ANONYMOUS")))

        requests().forEach { assertEquals(401, status(it)) }

        verifyNoInteractions(covers)
    }

    @Test
    fun `그룹이 없으면 커버 API는 404다`() {
        given(groups.findById(GROUP_ID)).willReturn(Optional.empty())
        authenticate(MEMBER_ID, UserRole.USER)

        requests().forEach { assertEquals(404, status(it)) }

        verifyNoInteractions(covers)
    }

    @Test
    fun `그룹원은 업로드 링크를 발급받고 url과 fileUploadId를 받는다`() {
        authenticate(MEMBER_ID, UserRole.USER)
        given(covers.createCardCoverUploadLink(GROUP_ID, CARD_ID, MEMBER_ID, "cover.png", "image/png", 1024L))
            .willReturn(UploadLinkResult(url = "https://upload.example/put", fileKey = "key-1", fileUploadId = "file-1"))

        mockMvc.perform(uploadLinkRequest("""{"fileName":"cover.png","contentType":"image/png","size":1024}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.url").value("https://upload.example/put"))
            .andExpect(jsonPath("$.fileUploadId").value("file-1"))
            .andExpect(jsonPath("$.fileKey").doesNotExist())
    }

    @Test
    fun `업로드 링크 요청의 파일명·MIME 타입·크기가 없거나 형식이 틀리면 400이다`() {
        authenticate(MEMBER_ID, UserRole.USER)

        listOf(
            """{"contentType":"image/png","size":1}""",
            """{"fileName":"a.png","size":1}""",
            """{"fileName":"a.png","contentType":"image/png"}""",
            """{"fileName":"a.png","contentType":"image/png","size":"1"}""",
            """{"fileName":"a.png","contentType":"image/png","size":1.5}""",
            """{"fileName":1,"contentType":"image/png","size":1}""",
        ).forEach { body ->
            assertEquals(400, mockMvc.perform(uploadLinkRequest(body)).andReturn().response.status, body)
        }

        verifyNoInteractions(covers)
    }

    @Test
    fun `커버 지정은 fileUploadId를 서비스에 전달하고 204로 응답한다`() {
        authenticate(MEMBER_ID, UserRole.USER)

        mockMvc.perform(coverRequest("""{"fileUploadId":"file-1"}""")).andExpect(status().isNoContent)

        verify(covers).updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, "file-1")
    }

    @Test
    fun `커버 지정에 fileUploadId가 없거나 문자열이 아니면 400이다`() {
        authenticate(MEMBER_ID, UserRole.USER)

        listOf("""{}""", """{"fileUploadId":1}""", """{"fileUploadId":null}""").forEach { body ->
            assertEquals(400, mockMvc.perform(coverRequest(body)).andReturn().response.status, body)
        }

        verifyNoInteractions(covers)
    }

    @Test
    fun `카드 아이디가 양의 정수가 아니면 400이다`() {
        authenticate(MEMBER_ID, UserRole.USER)

        listOf("0", "-1").forEach { cardId ->
            assertEquals(400, status(delete("/groups/$GROUP_ID/cards/$cardId/cover-image")), cardId)
            val update =
                post("/groups/$GROUP_ID/cards/$cardId/cover-image")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"fileUploadId":"f"}""")
            assertEquals(400, status(update), cardId)
        }

        verifyNoInteractions(covers)
    }

    @Test
    fun `커버 제거는 204로 응답한다`() {
        authenticate(MEMBER_ID, UserRole.USER)

        mockMvc.perform(delete("/groups/$GROUP_ID/cards/$CARD_ID/cover-image")).andExpect(status().isNoContent)

        verify(covers).deleteCardCover(GROUP_ID, CARD_ID, MEMBER_ID)
    }

    private fun requests(): List<MockHttpServletRequestBuilder> =
        listOf(
            uploadLinkRequest("""{"fileName":"cover.png","contentType":"image/png","size":1}"""),
            coverRequest("""{"fileUploadId":"file-1"}"""),
            delete("/groups/$GROUP_ID/cards/$CARD_ID/cover-image"),
        )

    private fun uploadLinkRequest(body: String) =
        post("/groups/$GROUP_ID/cards/$CARD_ID/cover-image/upload-link").contentType(MediaType.APPLICATION_JSON).content(body)

    private fun coverRequest(body: String) =
        post("/groups/$GROUP_ID/cards/$CARD_ID/cover-image").contentType(MediaType.APPLICATION_JSON).content(body)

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
