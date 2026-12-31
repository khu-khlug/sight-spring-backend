package com.sight.service

import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.domain.expoint.ExpointRule
import com.sight.domain.group.GroupCard
import com.sight.domain.group.GroupKanbanList
import com.sight.domain.group.GroupLogData
import com.sight.domain.group.GroupLogExpointChange
import com.sight.domain.group.GroupStatus
import com.sight.domain.group.testGroup
import com.sight.domain.member.Member
import com.sight.domain.member.StudentStatus
import com.sight.domain.member.UserStatus
import com.sight.repository.GroupCardRepository
import com.sight.repository.GroupKanbanListRepository
import com.sight.repository.GroupRecordRepository
import com.sight.repository.GroupRepository
import com.sight.repository.MemberRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.given
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Instant
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class GroupDeletedCardServiceTest {
    private val groups = mock<GroupRepository>()
    private val cards = mock<GroupCardRepository>()
    private val lists = mock<GroupKanbanListRepository>()
    private val members = mock<MemberRepository>()
    private val logs = mock<GroupLogService>()
    private val points = mock<PointService>()
    private val support = GroupRecordMutationSupport(members, groups, mock<GroupRecordRepository>(), cards, logs, points)
    private val service = GroupDeletedCardService(groups, cards, lists, members, logs, support)

    private val group = testGroup(id = GROUP_ID, status = GroupStatus.PROGRESS)
    private val list = GroupKanbanList(LIST_ID, GROUP_ID, "진행 중", 1L, NOW)
    private val card = GroupCard(CARD_ID, GROUP_ID, 6L, 2L, "삭제된 카드", 1L, NOW)

    @BeforeEach
    fun setUp() {
        card.delete(DELETED_AT)
        given(groups.existsById(GROUP_ID)).willReturn(true)
        given(groups.findLockedById(GROUP_ID)).willReturn(group)
        given(members.findForUpdateById(MEMBER_ID)).willReturn(mock())
        given(cards.findLockedIncludingDeletedById(CARD_ID)).willReturn(card)
        given(lists.findLockedByIdAndGroupId(LIST_ID, GROUP_ID)).willReturn(list)
        given(cards.findMaxPositionByListId(LIST_ID)).willReturn(null)
    }

    @Test
    fun `삭제된 카드 목록은 생성자 실명과 기록 수 및 총 개수를 함께 반환한다`() {
        given(cards.findByGroupIdAndDeletedAtIsNotNullOrderByDeletedAtDescIdDesc(any(), any())).willReturn(listOf(card))
        given(cards.countByGroupIdAndDeletedAtIsNotNull(GROUP_ID)).willReturn(21L)
        given(members.findAllById(listOf(2L))).willReturn(listOf(member(2L, "홍길동")))

        val result = service.listDeletedCards(GROUP_ID, 1)

        assertEquals(1, result.page)
        assertEquals(21L, result.totalCount)
        assertEquals(1, result.receivedCount)
        val item = result.cards.single()
        assertEquals(CARD_ID, item.id)
        assertEquals("삭제된 카드", item.title)
        assertEquals("홍길동", item.authorName)
        assertEquals(DELETED_AT, item.deletedAt)
        assertEquals(NOW, item.createdAt)
        val pageable = argumentCaptor<org.springframework.data.domain.Pageable>()
        verify(cards).findByGroupIdAndDeletedAtIsNotNullOrderByDeletedAtDescIdDesc(any(), pageable.capture())
        assertEquals(20L, pageable.firstValue.offset)
        assertEquals(20, pageable.firstValue.pageSize)
    }

    @Test
    fun `생성자 회원을 찾을 수 없으면 빈 이름으로 반환한다`() {
        given(cards.findByGroupIdAndDeletedAtIsNotNullOrderByDeletedAtDescIdDesc(any(), any())).willReturn(listOf(card))
        given(members.findAllById(listOf(2L))).willReturn(emptyList())

        assertEquals("", service.listDeletedCards(GROUP_ID, 0).cards.single().authorName)
    }

    @Test
    fun `범위를 넘는 페이지는 조회하지 않고 빈 목록과 요청한 페이지 번호를 반환한다`() {
        given(cards.countByGroupIdAndDeletedAtIsNotNull(GROUP_ID)).willReturn(3L)

        val result = service.listDeletedCards(GROUP_ID, Int.MAX_VALUE)

        assertEquals(Int.MAX_VALUE, result.page)
        assertEquals(0, result.receivedCount)
        assertEquals(3L, result.totalCount)
        verify(cards, never()).findByGroupIdAndDeletedAtIsNotNullOrderByDeletedAtDescIdDesc(any(), any())
    }

    @Test
    fun `그룹이 없으면 삭제된 카드 목록 조회는 404다`() {
        given(groups.existsById(GROUP_ID)).willReturn(false)

        assertThrows<NotFoundException> { service.listDeletedCards(GROUP_ID, 0) }
    }

    @Test
    fun `삭제된 카드를 복구하면 리스트 맨 끝에 넣고 카운트와 로그를 갱신하며 요청자에게 경험치를 준다`() {
        val stopped = testGroup(id = GROUP_ID, status = GroupStatus.STOP)
        given(groups.findLockedById(GROUP_ID)).willReturn(stopped)
        given(cards.findMaxPositionByListId(LIST_ID)).willReturn(5L)
        repeat(3) { card.increaseRecordCount(NOW) }
        val beforeCardCount = list.cardCount
        val beforeGroupCards = stopped.cardCount
        val beforeGroupRecords = stopped.recordCount

        TransactionSynchronizationManager.initSynchronization()
        try {
            service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID)

            assertFalse(card.isDeleted)
            assertEquals(LIST_ID, card.listId)
            assertEquals(6L, card.position)
            assertEquals(beforeCardCount + 1, list.cardCount)
            assertEquals(beforeGroupCards + 1, stopped.cardCount)
            assertEquals(beforeGroupRecords + 3, stopped.recordCount)
            assertEquals(3L, card.recordCount)
            assertEquals(GroupStatus.PROGRESS, stopped.status)
            verify(logs).createLog(
                GROUP_ID,
                MEMBER_ID,
                GroupLogData.CardRestored(CARD_ID, "삭제된 카드", LIST_ID, "진행 중"),
                GroupLogExpointChange(targetId = "3", point = ExpointRule.카드복구.point, memberIds = listOf(MEMBER_ID)),
            )
            verifyNoInteractions(points)
            TransactionSynchronizationManager.getSynchronizations().single().afterCommit()
            verify(points).givePoint(MEMBER_ID, ExpointRule.카드복구.point, "그룹 카드 복구")
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
        }
    }

    @Test
    fun `리스트가 비어 있으면 첫 위치에 복구한다`() {
        TransactionSynchronizationManager.initSynchronization()
        try {
            service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID)
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
        }

        assertEquals(1L, card.position)
        assertEquals(0L, group.recordCount)
    }

    @Test
    fun `종료된 그룹에서는 복구할 수 없고 아무것도 바꾸지 않는다`() {
        given(groups.findLockedById(GROUP_ID)).willReturn(testGroup(id = GROUP_ID, status = GroupStatus.SUCCESS))

        assertThrows<BadRequestException> { service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID) }

        assertRejectedWithoutChange()
    }

    @Test
    fun `삭제되지 않았거나 다른 그룹이거나 없는 카드는 404이며 다시 반영하지 않는다`() {
        val active = GroupCard(CARD_ID, GROUP_ID, 6L, 2L, "활성 카드", 1L, NOW)
        given(cards.findLockedIncludingDeletedById(CARD_ID)).willReturn(active)
        assertThrows<NotFoundException> { service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID) }

        val other = GroupCard(CARD_ID, 99L, 6L, 2L, "다른 그룹", 1L, NOW).apply { delete(DELETED_AT) }
        given(cards.findLockedIncludingDeletedById(CARD_ID)).willReturn(other)
        assertThrows<NotFoundException> { service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID) }

        given(cards.findLockedIncludingDeletedById(CARD_ID)).willReturn(null)
        assertThrows<NotFoundException> { service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID) }

        given(groups.findLockedById(GROUP_ID)).willReturn(null)
        assertThrows<NotFoundException> { service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID) }

        verifyNoInteractions(logs, points)
    }

    @Test
    fun `복구할 리스트가 이 그룹의 리스트가 아니면 400이다`() {
        given(lists.findLockedByIdAndGroupId(LIST_ID, GROUP_ID)).willReturn(null)

        assertThrows<BadRequestException> { service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID) }

        assertRejectedWithoutChange()
    }

    @Test
    fun `같은 카드를 두 번 복구하면 두 번째는 404이고 카운트와 로그는 한 번만 반영된다`() {
        TransactionSynchronizationManager.initSynchronization()
        try {
            service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID)
            assertThrows<NotFoundException> { service.restoreDeletedCard(GROUP_ID, MEMBER_ID, CARD_ID, LIST_ID) }
            assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size)
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
        }

        assertEquals(1L, list.cardCount)
        assertEquals(1L, group.cardCount)
        verify(logs).createLog(any(), any(), any(), any())
    }

    private fun assertRejectedWithoutChange() {
        assertEquals(true, card.isDeleted)
        assertNull(card.listId)
        assertEquals(0L, list.cardCount)
        verifyNoInteractions(logs, points)
    }

    private fun member(
        id: Long,
        realname: String,
    ) = Member(
        id = id,
        name = "user$id",
        admission = "20",
        realname = realname,
        college = "소프트웨어융합학과",
        grade = 3L,
        manager = false,
        studentStatus = StudentStatus.UNDERGRADUATE,
        email = "test@example.com",
        status = UserStatus.ACTIVE,
        khuisauthAt = Instant.now(),
        updatedAt = LocalDateTime.now(),
        createdAt = Instant.now(),
        lastLogin = Instant.now(),
        lastEnter = LocalDateTime.now(),
    )

    companion object {
        private const val GROUP_ID = 1L
        private const val CARD_ID = 3L
        private const val LIST_ID = 6L
        private const val MEMBER_ID = 7L
        private val NOW = Instant.parse("2026-01-01T00:00:00Z")
        private val DELETED_AT = Instant.parse("2026-02-01T00:00:00Z")
    }
}
