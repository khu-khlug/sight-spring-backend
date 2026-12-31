package com.sight.repository

import com.sight.domain.group.GroupCard

interface GroupCardRepositoryCustom {
    // 삭제 여부와 관계없이 카드 행을 잠그고 최신 상태로 조회한다. 삭제·복구·커버 변경처럼 카드 상태를 바꾸는 요청이 쓴다.
    fun findLockedIncludingDeletedById(id: Long): GroupCard?
}
