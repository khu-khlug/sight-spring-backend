package com.sight.service

import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.domain.expoint.ExpointRule
import com.sight.domain.group.GroupLogData
import com.sight.domain.group.GroupLogType
import com.sight.domain.group.GroupStatus
import com.sight.domain.group.testGroup
import com.sight.domain.group.testGroupMember
import com.sight.domain.notification.NotificationCategory
import com.sight.repository.GroupBookmarkRepository
import com.sight.repository.GroupMemberRepository
import com.sight.repository.GroupRepository
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.given
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class GroupServiceResumeGroupProgressTest {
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
        status: GroupStatus,
        memberIds: List<Long> = listOf(LEADER_ID, MEMBER_ID),
    ) = testGroup(id = GROUP_ID, title = "테스트 그룹", leaderMemberId = LEADER_ID, status = status).also {
        given(groupRepository.findLockedById(GROUP_ID)).willReturn(it)
        given(groupMemberRepository.findByGroupId(GROUP_ID)).willReturn(
            memberIds.map { memberId -> testGroupMember(groupId = GROUP_ID, memberId = memberId) },
        )
    }

    private fun verifyExpointReverted(
        fallbackRule: ExpointRule,
        fallbackMemberIds: List<Long> = listOf(LEADER_ID, MEMBER_ID),
    ) {
        verify(groupLogService).revertExpointChange(
            groupId = eq(GROUP_ID),
            actorMemberId = eq(LEADER_ID),
            targetId = eq(GROUP_ID.toString()),
            targetLogTypes = eq(setOf(GroupLogType.GROUP_ENDED_SUCCESS, GroupLogType.GROUP_ENDED_FAIL)),
            revertLog = eq(GroupLogData.GroupProgress),
            message = eq("<u>테스트 그룹</u> 그룹이 다시 진행 중입니다."),
            fallbackRule = eq(fallbackRule),
            fallbackMemberIds = eq(fallbackMemberIds),
        )
        // 되돌림이 로그를 함께 남기므로 재진행 로그를 따로 남기지 않는다.
        verify(groupLogService, never()).createLog(any(), any(), any(), anyOrNull())
    }

    private fun verifyMembersNotified(memberIds: List<Long> = listOf(LEADER_ID, MEMBER_ID)) {
        memberIds.forEach { memberId ->
            verify(notificationService).createNotification(
                eq(memberId),
                eq(NotificationCategory.GROUP),
                eq(""),
                eq("<a href=\"/group/$GROUP_ID\"><u>테스트 그룹</u></a> 그룹이 다시 진행 중입니다."),
                anyOrNull(),
            )
        }
    }

    @Test
    fun `성공 종료된 그룹을 다시 진행하면 진행 중으로 바꾸고 성공 종료 경험치를 회수한다`() {
        val group = stubGroup(GroupStatus.SUCCESS)
        val requestedAt = Instant.now()

        groupService.resumeGroupProgress(groupId = GROUP_ID, requesterId = LEADER_ID)

        assertEquals(GroupStatus.PROGRESS, group.status)
        assertFalse(group.lastActivityAt.isBefore(requestedAt))
        verifyExpointReverted(ExpointRule.성공종료후재진행)
        verifyMembersNotified()
    }

    @Test
    fun `실패 종료된 그룹을 다시 진행하면 실패 종료 경험치를 회수한다`() {
        val group = stubGroup(GroupStatus.FAIL)

        groupService.resumeGroupProgress(groupId = GROUP_ID, requesterId = LEADER_ID)

        assertEquals(GroupStatus.PROGRESS, group.status)
        verifyExpointReverted(ExpointRule.실패종료후재진행)
        verifyMembersNotified()
    }

    @Test
    fun `중단된 그룹을 다시 진행하면 경험치는 바꾸지 않고 재진행 로그와 알림만 남긴다`() {
        val group = stubGroup(GroupStatus.STOP)
        val requestedAt = Instant.now()

        groupService.resumeGroupProgress(groupId = GROUP_ID, requesterId = LEADER_ID)

        assertEquals(GroupStatus.PROGRESS, group.status)
        assertFalse(group.lastActivityAt.isBefore(requestedAt))
        verify(groupLogService).createLog(eq(GROUP_ID), eq(LEADER_ID), eq(GroupLogData.GroupProgress), isNull())
        verify(groupLogService, never()).revertExpointChange(any(), anyOrNull(), any(), any(), any(), any(), any(), any())
        verifyNoInteractions(pointService)
        verifyMembersNotified()
    }

    @Test
    fun `종료 후 시간이 지났어도 요청 시점의 그룹원을 경험치 회수 대상으로 넘긴다`() {
        stubGroup(GroupStatus.SUCCESS, memberIds = listOf(LEADER_ID, MEMBER_ID, OTHER_MEMBER_ID))

        groupService.resumeGroupProgress(groupId = GROUP_ID, requesterId = LEADER_ID)

        verifyExpointReverted(
            ExpointRule.성공종료후재진행,
            fallbackMemberIds = listOf(LEADER_ID, MEMBER_ID, OTHER_MEMBER_ID),
        )
        verifyMembersNotified(listOf(LEADER_ID, MEMBER_ID, OTHER_MEMBER_ID))
    }

    @Test
    fun `이미 진행 중인 그룹은 400이고 아무것도 바꾸지 않는다`() {
        val group = stubGroup(GroupStatus.PROGRESS)
        val lastActivityAt = group.lastActivityAt

        assertThrows<BadRequestException> {
            groupService.resumeGroupProgress(groupId = GROUP_ID, requesterId = LEADER_ID)
        }

        assertEquals(GroupStatus.PROGRESS, group.status)
        assertEquals(lastActivityAt, group.lastActivityAt)
        verifyNoInteractions(groupLogService, notificationService, pointService)
    }

    @Test
    fun `그룹이 없으면 404이고 아무것도 바꾸지 않는다`() {
        assertThrows<NotFoundException> {
            groupService.resumeGroupProgress(groupId = GROUP_ID, requesterId = LEADER_ID)
        }

        verifyNoInteractions(groupLogService, notificationService, pointService)
    }

    companion object {
        private const val GROUP_ID = 1L
        private const val LEADER_ID = 10L
        private const val MEMBER_ID = 11L
        private const val OTHER_MEMBER_ID = 12L
    }
}
