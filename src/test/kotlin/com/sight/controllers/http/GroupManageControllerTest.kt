package com.sight.controllers.http

import com.sight.core.auth.AuthAspect
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.service.GroupService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.context.annotation.EnableAspectJAutoProxy
import org.springframework.context.annotation.Import
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(
    com.sight.controllers.http.GroupManageController::class,
    excludeAutoConfiguration = [SecurityAutoConfiguration::class],
)
@Import(AuthAspect::class)
@EnableAspectJAutoProxy
class GroupManageControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var groupService: GroupService

    @AfterEach
    fun tearDown() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `운영진은 그룹을 중단할 수 있다`() {
        authenticate(MANAGER_ID, UserRole.MANAGER)

        mockMvc.perform(put("/groups/$GROUP_ID/status/stop")).andExpect(status().isNoContent)

        verify(groupService).stopGroup(GROUP_ID, MANAGER_ID)
    }

    @Test
    fun `그룹장이라도 운영진이 아니면 그룹을 중단할 수 없다`() {
        authenticate(LEADER_ID, UserRole.USER)

        mockMvc.perform(put("/groups/$GROUP_ID/status/stop")).andExpect(status().isForbidden)

        verify(groupService, never()).stopGroup(any(), any())
    }

    @Test
    fun `인증되지 않으면 그룹을 중단할 수 없다`() {
        // 인증 정보가 비어 있으면 local 프로필의 MockAuthenticationFilter가 운영진으로 인증하므로 익명 인증으로 비로그인 상태를 만든다.
        SecurityContextHolder.getContext().authentication =
            AnonymousAuthenticationToken(
                "anonymous-key",
                "anonymousUser",
                listOf(SimpleGrantedAuthority("ROLE_ANONYMOUS")),
            )

        mockMvc.perform(put("/groups/$GROUP_ID/status/stop")).andExpect(status().isUnauthorized)

        verify(groupService, never()).stopGroup(any(), any())
    }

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
        private const val MANAGER_ID = 9L
    }
}
