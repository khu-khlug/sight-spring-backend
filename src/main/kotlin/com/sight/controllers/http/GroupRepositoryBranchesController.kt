package com.sight.controllers.http

import com.sight.controllers.http.dto.ListGroupRepositoryBranchResponse
import com.sight.controllers.http.dto.ListGroupRepositoryBranchesResponse
import com.sight.core.auth.Auth
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.exception.BadRequestException
import com.sight.core.groupauth.GroupAuth
import com.sight.core.groupauth.GroupPermission
import com.sight.service.GroupRepositoryBranchesService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class GroupRepositoryBranchesController(
    private val groupRepositoryBranchesService: GroupRepositoryBranchesService,
) {
    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.VIEWER], groupId = "groupId", allowManager = false)
    @GetMapping("/groups/{groupId}/repository/branches")
    fun listGroupRepositoryBranches(
        @PathVariable groupId: Long,
        @RequestParam(required = false) url: String?,
        @RequestParam(required = false) refresh: String?,
        requester: Requester,
    ): ListGroupRepositoryBranchesResponse {
        val refreshValue = refresh ?: "false"
        if (refreshValue != "true" && refreshValue != "false") {
            throw BadRequestException("refresh는 true 또는 false여야 합니다.")
        }
        val result =
            groupRepositoryBranchesService.listBranches(
                groupId = groupId,
                requesterId = requester.userId,
                repositoryUrl = url ?: throw BadRequestException("url은 필수입니다."),
                refresh = refreshValue == "true",
            )
        return ListGroupRepositoryBranchesResponse(
            branches =
                result.branches.map { branch ->
                    ListGroupRepositoryBranchResponse(
                        name = branch.name,
                        isDefault = branch.isDefault,
                    )
                },
        )
    }
}
