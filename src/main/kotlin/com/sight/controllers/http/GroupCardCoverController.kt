package com.sight.controllers.http

import com.sight.controllers.http.dto.CreateGroupCardCoverUploadLinkRequest
import com.sight.controllers.http.dto.CreateGroupCardCoverUploadLinkResponse
import com.sight.controllers.http.dto.UpdateGroupCardCoverRequest
import com.sight.core.auth.Auth
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.groupauth.GroupAuth
import com.sight.core.groupauth.GroupPermission
import com.sight.service.GroupCardCoverService
import jakarta.validation.constraints.Positive
import org.springframework.http.HttpStatus
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@Validated
@RestController
class GroupCardCoverController(
    private val groupCardCoverService: GroupCardCoverService,
) {
    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.MEMBER], groupId = "groupId", allowManager = false)
    @PostMapping("/groups/{groupId}/cards/{cardId}/cover-image/upload-link")
    @ResponseStatus(HttpStatus.OK)
    fun createGroupCardCoverUploadLink(
        @PathVariable @Positive groupId: Long,
        @PathVariable @Positive cardId: Long,
        @RequestBody request: CreateGroupCardCoverUploadLinkRequest,
        requester: Requester,
    ): CreateGroupCardCoverUploadLinkResponse {
        val result =
            groupCardCoverService.createCardCoverUploadLink(
                groupId = groupId,
                cardId = cardId,
                memberId = requester.userId,
                fileName = request.fileName,
                contentType = request.contentType,
                size = request.size,
            )
        return CreateGroupCardCoverUploadLinkResponse(url = result.url, fileUploadId = result.fileUploadId)
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.MEMBER], groupId = "groupId", allowManager = false)
    @PostMapping("/groups/{groupId}/cards/{cardId}/cover-image")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun updateGroupCardCover(
        @PathVariable @Positive groupId: Long,
        @PathVariable @Positive cardId: Long,
        @RequestBody request: UpdateGroupCardCoverRequest,
        requester: Requester,
    ) {
        groupCardCoverService.updateCardCover(groupId, cardId, requester.userId, request.fileUploadId)
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.MEMBER], groupId = "groupId", allowManager = false)
    @DeleteMapping("/groups/{groupId}/cards/{cardId}/cover-image")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteGroupCardCover(
        @PathVariable @Positive groupId: Long,
        @PathVariable @Positive cardId: Long,
        requester: Requester,
    ) {
        groupCardCoverService.deleteCardCover(groupId, cardId, requester.userId)
    }
}
