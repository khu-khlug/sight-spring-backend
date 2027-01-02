package com.sight.core.auth

data class Requester(
    val userId: Long,
    val role: UserRole,
) {
    // 요청자가 운영진인지 나타낸다. role에서 계산하므로 따로 저장하지 않는다.
    val isManager: Boolean
        get() = role == UserRole.MANAGER
}
