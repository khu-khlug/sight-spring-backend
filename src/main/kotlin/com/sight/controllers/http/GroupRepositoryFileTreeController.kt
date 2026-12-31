package com.sight.controllers.http

import com.sight.controllers.http.dto.GetGroupRepositoryFileTreeResponse
import com.sight.controllers.http.dto.GroupRepositoryFileTreeEntryResponse
import com.sight.core.auth.Auth
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.exception.BadRequestException
import com.sight.core.groupauth.GroupAuth
import com.sight.core.groupauth.GroupPermission
import com.sight.service.GroupRepositoryFileTreeService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class GroupRepositoryFileTreeController(
    private val groupRepositoryFileTreeService: GroupRepositoryFileTreeService,
) {
    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.VIEWER, GroupPermission.MEMBER], groupId = "groupId", allowManager = false)
    @GetMapping("/groups/{groupId}/repository/file-tree")
    fun getGroupRepositoryFileTree(
        @PathVariable groupId: Long,
        @RequestParam(required = false) url: String?,
        @RequestParam(required = false) branch: String?,
        @RequestParam(required = false) commitSha: String?,
        @RequestParam(required = false) refresh: String?,
        requester: Requester,
    ): GetGroupRepositoryFileTreeResponse {
        val refreshValue = refresh ?: "false"
        if (refreshValue != "true" && refreshValue != "false") {
            throw BadRequestException("refresh는 true 또는 false여야 합니다.")
        }
        val result =
            groupRepositoryFileTreeService.getFileTree(
                groupId = groupId,
                requesterId = requester.userId,
                repositoryUrl = url ?: throw BadRequestException("url은 필수입니다."),
                branch = branch,
                commitSha = commitSha,
                refresh = refreshValue == "true",
            )
        return GetGroupRepositoryFileTreeResponse(
            commitSha = result.commitSha,
            truncated = result.truncated,
            entries =
                result.entries.map { entry ->
                    GroupRepositoryFileTreeEntryResponse(
                        path = entry.path,
                        type = entry.type,
                        rawUrl = entry.rawUrl,
                    )
                },
        )
    }
}
