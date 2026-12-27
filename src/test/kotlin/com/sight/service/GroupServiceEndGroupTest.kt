package com.sight.service

import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.domain.group.Group
import com.sight.domain.group.GroupLogData
import com.sight.domain.group.GroupLogExpointChange
import com.sight.domain.group.GroupStatus
import com.sight.domain.group.testGroup
import com.sight.domain.group.testGroupMember
import com.sight.domain.notification.NotificationCategory
import com.sight.repository.GroupBookmarkRepository
import com.sight.repository.GroupMemberRepository
import com.sight.repository.GroupRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.given
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions

class GroupServiceEndGroupTest {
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

    private fun stubGroup(
        groupId: Long = 1L,
        status: GroupStatus = GroupStatus.PROGRESS,
        memberIds: List<Long> = listOf(10L, 11L),
    ): Group {
        val group = testGroup(id = groupId, title = "<b>그룹</b>", status = status)
        given(groupRepository.findLockedById(groupId)).willReturn(group)
        given(groupMemberRepository.findByGroupId(groupId)).willReturn(memberIds.map { testGroupMember(groupId = groupId, memberId = it) })
        return group
    }

    private fun verifyNoSideEffects() {
        verifyNoInteractions(pointService, notificationService, groupLogService)
    }

    @Test
    fun `성공으로 종료하면 그룹원 전체에게 90 경험치와 알림을 보내고 로그에 변동을 남긴다`() {
        val group = stubGroup()

        groupService.endGroup(groupId = 1L, requesterId = 10L, result = GroupStatus.SUCCESS)

        assertEquals(GroupStatus.SUCCESS, group.status)
        verify(groupLogService).createLog(
            groupId = eq(1L),
            actorMemberId = eq(10L),
            data = eq(GroupLogData.GroupEndedSuccess),
            expointChange = eq(GroupLogExpointChange(targetId = "1", point = 90, memberIds = listOf(10L, 11L))),
        )
        listOf(10L, 11L).forEach { memberId ->
            verify(pointService).givePoint(
                targetUserId = eq(memberId),
                point = eq(90),
                message = argThat { contains("종료(성공)") },
            )
            verify(notificationService).createNotification(
                userId = eq(memberId),
                category = eq(NotificationCategory.GROUP),
                title = eq(""),
                // 그룹 이름의 HTML은 이스케이프한다.
                content = argThat { contains("종료(성공)") && contains("&lt;b&gt;그룹&lt;/b&gt;") },
                url = anyOrNull(),
            )
        }
        // 종료는 활동이 아니므로 최근 활동 일시를 갱신하지 않는다.
        verify(groupRepository, never()).recordActivityById(any(), any())
    }

    @Test
    fun `실패로 종료하면 그룹원 전체에게 70 경험치를 보내고 실패 로그를 남긴다`() {
        val group = stubGroup()

        groupService.endGroup(groupId = 1L, requesterId = 20L, result = GroupStatus.FAIL)

        assertEquals(GroupStatus.FAIL, group.status)
        verify(groupLogService).createLog(
            groupId = eq(1L),
            actorMemberId = eq(20L),
            data = eq(GroupLogData.GroupEndedFail),
            expointChange = eq(GroupLogExpointChange(targetId = "1", point = 70, memberIds = listOf(10L, 11L))),
        )
        listOf(10L, 11L).forEach { memberId ->
            verify(pointService).givePoint(
                targetUserId = eq(memberId),
                point = eq(70),
                message = argThat { contains("종료(실패)") },
            )
        }
    }

    @Test
    fun `그룹 행을 잠근 뒤 그룹원을 조회한다`() {
        stubGroup()

        groupService.endGroup(groupId = 1L, requesterId = 10L, result = GroupStatus.SUCCESS)

        // 같은 행을 잠그는 탈퇴 요청은 종료가 끝난 뒤 처리되므로, 종료 시점의 그룹원에게만 경험치를 보낸다.
        val order = inOrder(groupRepository, groupMemberRepository)
        order.verify(groupRepository).findLockedById(1L)
        order.verify(groupMemberRepository).findByGroupId(1L)
        verify(groupRepository, never()).findById(any())
    }

    @Test
    fun `그룹원이 없으면 경험치와 알림 없이 종료하고 변동 기록을 남기지 않는다`() {
        val group = stubGroup(memberIds = emptyList())

        groupService.endGroup(groupId = 1L, requesterId = 10L, result = GroupStatus.SUCCESS)

        assertEquals(GroupStatus.SUCCESS, group.status)
        verify(groupLogService).createLog(
            groupId = eq(1L),
            actorMemberId = eq(10L),
            data = eq(GroupLogData.GroupEndedSuccess),
            expointChange = isNull(),
        )
        verifyNoInteractions(pointService, notificationService)
    }

    @Test
    fun `종료 결과가 성공 또는 실패가 아니면 400이다`() {
        val group = stubGroup()

        listOf(GroupStatus.PROGRESS, GroupStatus.STOP).forEach { status ->
            assertThrows<BadRequestException> { groupService.endGroup(1L, 10L, status) }
        }
        assertEquals(GroupStatus.PROGRESS, group.status)
        // 요청 값이 잘못되었으면 그룹 행을 잠그지 않는다.
        verify(groupRepository, never()).findLockedById(any())
        verifyNoSideEffects()
    }

    @Test
    fun `중단되었거나 먼저 처리된 요청으로 이미 종료된 그룹은 400이고 경험치·알림·로그를 남기지 않는다`() {
        listOf(GroupStatus.STOP, GroupStatus.SUCCESS, GroupStatus.FAIL).forEach { status ->
            val group = stubGroup(status = status)

            assertThrows<BadRequestException> { groupService.endGroup(1L, 10L, GroupStatus.SUCCESS) }
            assertEquals(status, group.status)
        }
        verifyNoSideEffects()
    }

    @Test
    fun `그룹이 없으면 404이다`() {
        given(groupRepository.findLockedById(1L)).willReturn(null)

        assertThrows<NotFoundException> { groupService.endGroup(1L, 10L, GroupStatus.SUCCESS) }
        verifyNoSideEffects()
    }
}
