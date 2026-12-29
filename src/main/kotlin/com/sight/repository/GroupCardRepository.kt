package com.sight.repository

import com.sight.domain.group.GroupCard
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface GroupCardRepository : JpaRepository<GroupCard, Long>, GroupCardRepositoryCustom {
    // 그룹의 삭제되지 않은 카드(비활성 포함)를 카드 수정 시각 내림차순(같으면 아이디 내림차순)으로 조회한다.
    fun findByGroupIdAndDeletedAtIsNullOrderByUpdatedAtDescIdDesc(
        groupId: Long,
        pageable: Pageable,
    ): List<GroupCard>

    // 그룹의 삭제된 카드를 삭제 일시 내림차순(같으면 아이디 내림차순)으로 조회한다.
    fun findByGroupIdAndDeletedAtIsNotNullOrderByDeletedAtDescIdDesc(
        groupId: Long,
        pageable: Pageable,
    ): List<GroupCard>

    fun countByGroupIdAndDeletedAtIsNotNull(groupId: Long): Long

    // 리스트에 속한 카드(삭제된 카드는 리스트에서 빠지므로 제외된다)의 가장 큰 위치. 카드가 없으면 null이다.
    @Query("select max(c.position) from GroupCard c where c.listId = :listId")
    fun findMaxPositionByListId(
        @Param("listId") listId: Long,
    ): Long?
}
