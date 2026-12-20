package com.sight.controllers.http

import com.sight.controllers.http.dto.ListGroupDeletedCardsResponse
import com.sight.controllers.http.dto.RestoreGroupDeletedCardRequest
import com.sight.core.auth.Auth
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.groupauth.GroupAuth
import com.sight.core.groupauth.GroupPermission
import com.sight.service.GroupDeletedCardService
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Positive
import org.springframework.http.HttpStatus
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@Validated
@RestController
class GroupDeletedCardController(
    private val groupDeletedCardService: GroupDeletedCardService,
) {
    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.MEMBER], groupId = "groupId", allowManager = false)
    @GetMapping("/groups/{groupId}/deleted-cards")
    fun listGroupDeletedCards(
        @PathVariable @Positive groupId: Long,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
    ): ListGroupDeletedCardsResponse = ListGroupDeletedCardsResponse.from(groupDeletedCardService.listDeletedCards(groupId, page))

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.MEMBER], groupId = "groupId", allowManager = false)
    @PostMapping("/groups/{groupId}/deleted-cards/{cardId}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun restoreGroupDeletedCard(
        @PathVariable @Positive groupId: Long,
        @PathVariable @Positive cardId: Long,
        @Valid @RequestBody request: RestoreGroupDeletedCardRequest,
        requester: Requester,
    ) {
        groupDeletedCardService.restoreDeletedCard(groupId, requester.userId, cardId, request.targetListId.toLong())
    }
}
