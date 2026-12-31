package com.sight.repository

import com.sight.domain.group.GroupCard
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.springframework.stereotype.Repository

@Repository
class GroupCardRepositoryImpl(private val entityManager: EntityManager) : GroupCardRepositoryCustom {
    override fun findLockedIncludingDeletedById(id: Long): GroupCard? {
        entityManager.flush()
        val card = entityManager.find(GroupCard::class.java, id, LockModeType.PESSIMISTIC_WRITE) ?: return null
        // 잠그기 전에 읽어 둔 카드도 잠금 획득 후의 상태를 기준으로 변경한다.
        entityManager.refresh(card, LockModeType.PESSIMISTIC_WRITE)
        return card
    }
}
