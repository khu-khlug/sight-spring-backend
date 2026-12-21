package com.sight.service

import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.domain.group.GroupLogData
import com.sight.domain.group.GroupStatus
import com.sight.domain.group.testGroup
import com.sight.domain.group.testGroupMember
import com.sight.domain.notification.NotificationCategory
import com.sight.repository.GroupBookmarkRepository
import com.sight.repository.GroupMemberRepository
import com.sight.repository.GroupRepository
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.given
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import kotlin.test.assertEquals

class GroupServiceStopGroupTest {
    private val groupRepository = mock<GroupRepository>()
    private val groupMemberRepository = mock<GroupMemberRepository>()
    private val pointService = mock<PointService>()
    private val notificationService = mock<NotificationService>()
    private val groupLogService = mock<GroupLogService>()
    private val groupService =
        GroupService(
            integerIdService = mock<IntegerIdService>(),
            groupRepository = groupRepository,
            groupBookmarkRepository = mock<GroupBookmarkRepository>(),
            groupMemberRepository = groupMemberRepository,
            pointService = pointService,
            notificationService = notificationService,
            groupLogService = groupLogService,
        )

    private fun stubGroup(status: GroupStatus) =
        testGroup(id = GROUP_ID, title = "테스트 그룹", leaderMemberId = LEADER_ID, status = status).also {
            given(groupRepository.findLockedById(GROUP_ID)).willReturn(it)
            given(groupMemberRepository.findByGroupId(GROUP_ID)).willReturn(
                listOf(
                    testGroupMember(groupId = GROUP_ID, memberId = LEADER_ID),
                    testGroupMember(groupId = GROUP_ID, memberId = MEMBER_ID),
                ),
            )
        }

    @Test
    fun `운영진은 진행 중인 그룹을 중단하고 그룹원 전체에게 알리고 중단 로그를 남긴다`() {
        val group = stubGroup(GroupStatus.PROGRESS)
        val lastActivityAt = group.lastActivityAt

        groupService.stopGroup(groupId = GROUP_ID, requesterId = MANAGER_ID)

        assertEquals(GroupStatus.STOP, group.status)
        // 중단은 활동이 아니므로 최근 활동 일시를 바꾸지 않는다.
        assertEquals(lastActivityAt, group.lastActivityAt)
        verify(groupLogService).createLog(eq(GROUP_ID), eq(MANAGER_ID), eq(GroupLogData.GroupStopped), isNull())
        listOf(LEADER_ID, MEMBER_ID).forEach { memberId ->
            verify(notificationService).createNotification(
                eq(memberId),
                eq(NotificationCategory.GROUP),
                eq(""),
                eq("<a href=\"/group/$GROUP_ID\"><u>테스트 그룹</u></a> 그룹이 중단되었습니다."),
                anyOrNull(),
            )
        }
        verifyNoInteractions(pointService)
    }

    @Test
    fun `이미 중단됐거나 종료된 그룹은 400이고 아무것도 바꾸지 않는다`() {
        listOf(GroupStatus.STOP, GroupStatus.SUCCESS, GroupStatus.FAIL).forEach { status ->
            val group = stubGroup(status)
            val lastActivityAt = group.lastActivityAt

            assertThrows<BadRequestException> {
                groupService.stopGroup(groupId = GROUP_ID, requesterId = MANAGER_ID)
            }

            assertEquals(status, group.status)
            assertEquals(lastActivityAt, group.lastActivityAt)
        }
        verifyNoInteractions(groupLogService, notificationService, pointService)
    }

    @Test
    fun `그룹이 없으면 404이고 아무것도 바꾸지 않는다`() {
        assertThrows<NotFoundException> {
            groupService.stopGroup(groupId = GROUP_ID, requesterId = MANAGER_ID)
        }

        verifyNoInteractions(groupLogService, notificationService, pointService)
    }

    companion object {
        private const val GROUP_ID = 1L
        private const val LEADER_ID = 10L
        private const val MEMBER_ID = 11L
        private const val MANAGER_ID = 20L
    }
}
