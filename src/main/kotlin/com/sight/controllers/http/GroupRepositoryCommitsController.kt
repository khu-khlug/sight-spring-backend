package com.sight.controllers.http

import com.sight.controllers.http.dto.ListGroupRepositoryCommitResponse
import com.sight.controllers.http.dto.ListGroupRepositoryCommitsResponse
import com.sight.core.auth.Auth
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.exception.BadRequestException
import com.sight.core.groupauth.GroupAuth
import com.sight.core.groupauth.GroupPermission
import com.sight.service.GroupRepositoryCommitsService
import jakarta.validation.constraints.Min
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class GroupRepositoryCommitsController(
    private val groupRepositoryCommitsService: GroupRepositoryCommitsService,
) {
    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.VIEWER], groupId = "groupId", allowManager = false)
    @GetMapping("/groups/{groupId}/repository/commits")
    fun listGroupRepositoryCommits(
        @PathVariable groupId: Long,
        @RequestParam(required = false) url: String?,
        @RequestParam(required = false) branch: String?,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(required = false) refresh: String?,
        requester: Requester,
    ): ListGroupRepositoryCommitsResponse {
        val refreshValue = refresh ?: "false"
        if (refreshValue != "true" && refreshValue != "false") {
            throw BadRequestException("refresh는 true 또는 false여야 합니다.")
        }
        val result =
            groupRepositoryCommitsService.listCommits(
                groupId = groupId,
                requesterId = requester.userId,
                repositoryUrl = url ?: throw BadRequestException("url은 필수입니다."),
                branch = branch ?: throw BadRequestException("branch는 필수입니다."),
                page = page,
                refresh = refreshValue == "true",
            )
        return ListGroupRepositoryCommitsResponse(
            page = result.page,
            receivedCount = result.receivedCount,
            hasMore = result.hasMore,
            commits =
                result.commits.map { commit ->
                    ListGroupRepositoryCommitResponse(
                        sha = commit.sha,
                        message = commit.message,
                    )
                },
        )
    }
}
