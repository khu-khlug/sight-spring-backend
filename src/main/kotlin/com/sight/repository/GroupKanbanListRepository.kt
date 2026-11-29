package com.sight.repository

import com.sight.domain.group.GroupKanbanList
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface GroupKanbanListRepository : JpaRepository<GroupKanbanList, Long> {
    // 그룹에 속한 리스트를 잠그고 조회한다. 다른 그룹의 리스트이거나 없으면 null이다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from GroupKanbanList l where l.id = :id and l.groupId = :groupId")
    fun findLockedByIdAndGroupId(
        @Param("id") id: Long,
        @Param("groupId") groupId: Long,
    ): GroupKanbanList?
}
