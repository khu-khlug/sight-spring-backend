package com.sight.controllers.http

import com.sight.core.auth.Auth
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.service.GroupService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// 그룹 관리 관련 운영진 전용 API
@RestController
class GroupManageController(
    private val groupService: GroupService,
) {
    @Auth([UserRole.MANAGER])
    @PutMapping("/groups/{groupId}/status/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun stopGroup(
        @PathVariable groupId: Long,
        requester: Requester,
    ) {
        groupService.stopGroup(groupId = groupId, requesterId = requester.userId)
    }
}
