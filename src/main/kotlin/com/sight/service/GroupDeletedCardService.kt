package com.sight.service

import com.sight.core.exception.BadRequestException
import com.sight.core.exception.NotFoundException
import com.sight.domain.expoint.ExpointRule
import com.sight.domain.group.GroupLogData
import com.sight.domain.group.GroupLogExpointChange
import com.sight.repository.GroupCardRepository
import com.sight.repository.GroupKanbanListRepository
import com.sight.repository.GroupRepository
import com.sight.repository.MemberRepository
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

data class DeletedCardListItem(
    val id: Long,
    val title: String,
    val authorName: String,
    val recordCount: Long,
    val createdAt: Instant,
    val deletedAt: Instant,
)

data class DeletedCardListResult(
    val page: Int,
    val totalCount: Long,
    val receivedCount: Int,
    val cards: List<DeletedCardListItem>,
)

@Service
class GroupDeletedCardService(
    private val groups: GroupRepository,
    private val cards: GroupCardRepository,
    private val lists: GroupKanbanListRepository,
    private val members: MemberRepository,
    private val logs: GroupLogService,
    private val support: GroupRecordMutationSupport,
) {
    // 삭제 일시 내림차순(같으면 아이디 내림차순)으로 한 페이지를 읽는다. 그룹 상태와 관계없이 조회한다.
    @Transactional(readOnly = true)
    fun listDeletedCards(
        groupId: Long,
        page: Int,
    ): DeletedCardListResult {
        if (!groups.existsById(groupId)) throw NotFoundException("그룹을 찾을 수 없습니다.")
        // 시작 위치가 DB가 받는 정수 범위를 넘으면 조회하지 않고 빈 페이지로 응답한다.
        val deleted =
            if (page.toLong() * PAGE_SIZE > Int.MAX_VALUE) {
                emptyList()
            } else {
                cards.findByGroupIdAndDeletedAtIsNotNullOrderByDeletedAtDescIdDesc(groupId, PageRequest.of(page, PAGE_SIZE))
            }
        // 탈퇴해도 회원 행과 실명은 남으므로 생성자 이름은 조회 시점의 회원 실명을 쓴다.
        val authorNames = members.findAllById(deleted.map { it.authorMemberId }.distinct()).associate { it.id to it.realname }
        return DeletedCardListResult(
            page = page,
            totalCount = cards.countByGroupIdAndDeletedAtIsNotNull(groupId),
            receivedCount = deleted.size,
            cards =
                deleted.map {
                    DeletedCardListItem(
                        id = it.id,
                        title = it.title,
                        authorName = authorNames[it.authorMemberId].orEmpty(),
                        recordCount = it.recordCount,
                        createdAt = it.createdAt,
                        deletedAt = requireNotNull(it.deletedAt),
                    )
                },
        )
    }

    // 잠금 순서는 회원 → 그룹 → 카드 → 리스트다. 같은 카드의 동시 복구는 카드 잠금에서 직렬화돼 한 요청만 성공한다.
    @Transactional
    fun restoreDeletedCard(
        groupId: Long,
        memberId: Long,
        cardId: Long,
        targetListId: Long,
    ) {
        members.findForUpdateById(memberId) ?: throw NotFoundException("회원을 찾을 수 없습니다.")
        val group = groups.findLockedById(groupId) ?: throw NotFoundException("그룹을 찾을 수 없습니다.")
        if (group.status.isEnded) throw BadRequestException("종료된 그룹입니다.")
        val card =
            cards.findLockedIncludingDeletedById(cardId)?.takeIf { it.groupId == groupId && it.isDeleted }
                ?: throw NotFoundException("삭제된 카드를 찾을 수 없습니다.")
        val list = lists.findLockedByIdAndGroupId(targetListId, groupId) ?: throw BadRequestException("복구할 리스트를 찾을 수 없습니다.")

        val now = Instant.now()
        // 리스트 맨 끝에 넣는다. 리스트의 카드 수와 위치는 같은 잠금 아래에서 읽으므로 동시 변경과 겹치지 않는다.
        val position = (cards.findMaxPositionByListId(list.id) ?: 0L) + 1
        card.restore(list.id, position, now)
        group.increaseCardCount()
        list.increaseCardCount()
        // 카드의 recordCount는 삭제되지 않은 기록 수이며 개별 삭제된 기록은 복구하지 않는다.
        group.increaseRecordCount(card.recordCount)
        group.resumeByActivity()
        group.recordActivity(now)
        val point = ExpointRule.카드복구.point
        logs.createLog(
            groupId = groupId,
            actorMemberId = memberId,
            data = GroupLogData.CardRestored(card.id, card.title, list.id, list.title),
            expointChange = GroupLogExpointChange(targetId = card.id.toString(), point = point, memberIds = listOf(memberId)),
        )
        support.givePointAfterCommit(memberId, point, "그룹 카드 복구")
    }

    companion object {
        const val PAGE_SIZE: Int = 20
    }
}
