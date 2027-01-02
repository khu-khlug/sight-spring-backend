package com.sight.controllers.http

import com.sight.controllers.http.dto.AddGroupDiscordChannelMemberRequest
import com.sight.controllers.http.dto.CreateGroupDiscordChannelResponse
import com.sight.controllers.http.dto.CreateGroupRequest
import com.sight.controllers.http.dto.CreateGroupResponse
import com.sight.controllers.http.dto.GetGroupInfoResponse
import com.sight.controllers.http.dto.GroupInfoActivityResponse
import com.sight.controllers.http.dto.GroupInfoExposureResponse
import com.sight.controllers.http.dto.GroupInfoRequesterResponse
import com.sight.controllers.http.dto.GroupLeaderResponse
import com.sight.controllers.http.dto.GroupResponse
import com.sight.controllers.http.dto.ListGroupsResponse
import com.sight.controllers.http.dto.PublishPortfolioResponse
import com.sight.controllers.http.dto.UpdateGroupRequest
import com.sight.core.auth.Auth
import com.sight.core.auth.Requester
import com.sight.core.auth.UserRole
import com.sight.core.groupauth.GroupAuth
import com.sight.core.groupauth.GroupPermission
import com.sight.service.GroupDiscordChannelService
import com.sight.service.GroupInfoService
import com.sight.service.GroupService
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
class GroupController(
    private val groupDiscordChannelService: GroupDiscordChannelService,
    private val groupMatchingService: com.sight.service.GroupMatchingService,
    private val groupService: GroupService,
    private val groupInfoService: GroupInfoService,
) {
    @Auth([UserRole.USER, UserRole.MANAGER])
    @GetMapping("/groups")
    fun listGroups(
        @RequestParam(defaultValue = "0") @Min(0) offset: Int,
        @RequestParam(defaultValue = "10") @Min(1) @Max(100) limit: Int,
        @RequestParam(required = false) bookmarked: Boolean?,
        @RequestParam(required = false) joined: Boolean?,
        @RequestParam(required = false) category: List<String>?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) interest: String?,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) orderBy: String?,
        requester: Requester,
    ): ListGroupsResponse {
        val result =
            groupService.listGroupsByQuery(
                offset = offset,
                limit = limit,
                bookmarked = bookmarked,
                joined = joined,
                categories = category,
                state = state,
                interest = interest,
                keyword = keyword,
                orderBy = orderBy,
                requesterId = requester.userId,
            )

        return ListGroupsResponse(
            count = result.count,
            groups =
                result.groups.map { group ->
                    GroupResponse(
                        id = group.id.toString(),
                        category = group.category,
                        title = group.title,
                        state = group.state,
                        countMember = group.countMember,
                        allowJoin = group.allowJoin,
                        createdAt = group.createdAt,
                        leader =
                            GroupLeaderResponse(
                                userId = group.leader.userId,
                                name = group.leader.name,
                            ),
                    )
                },
        )
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.VIEWER], groupId = "groupId", allowManager = false)
    @GetMapping("/groups/{groupId}/info")
    fun getGroupInfo(
        @PathVariable groupId: Long,
        requester: Requester,
    ): GetGroupInfoResponse {
        val result = groupInfoService.getGroupInfoById(groupId = groupId, requesterId = requester.userId)

        return GetGroupInfoResponse(
            id = result.id.toString(),
            title = result.title,
            description = result.description,
            category = result.category.name,
            status = result.status.name,
            requesterInfo =
                GroupInfoRequesterResponse(
                    userRole = result.requesterRole.name,
                    isBookmarked = result.isBookmarked,
                    isInChatRoom = result.isInChatRoom,
                ),
            // 현재 특수 조직이나 트랙 관련 구현이 없어 항상 null이다.
            specialOrganization = null,
            interests = result.interests?.map { it.name },
            techStack = result.techStack,
            repositoryUrls = result.repositoryUrls,
            memberCount = result.memberCount,
            activity =
                GroupInfoActivityResponse(
                    listCount = result.listCount,
                    cardCount = result.cardCount,
                    recordCount = result.recordCount,
                ),
            createdAt = result.createdAt,
            lastActivityAt = result.lastActivityAt,
            allowJoin = result.allowJoin,
            visibility = result.visibility.name,
            exposure =
                GroupInfoExposureResponse(
                    isPortfolioPublished = result.isPortfolioPublished,
                    portfolioListCount = result.portfolioListCount,
                    portfolioCardCount = result.portfolioCardCount,
                    seminarCount = result.seminarCount,
                    reportCount = result.reportCount,
                ),
            hasChatRoom = result.hasChatRoom,
            chatRoomUrl = result.chatRoomUrl,
        )
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.LEADER, GroupPermission.MANAGER], groupId = "groupId", allowManager = false)
    @PutMapping("/groups/{groupId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun updateGroup(
        @PathVariable groupId: Long,
        @Valid @RequestBody request: UpdateGroupRequest,
        requester: Requester,
    ) {
        groupService.updateGroup(
            groupId = groupId,
            requesterId = requester.userId,
            isManager = requester.isManager,
            title = request.title!!,
            description = request.description,
            category = request.category!!,
            interests = request.interests,
            techStack = request.techStack,
            repositoryUrls = request.repositoryUrls,
            allowJoin = request.allowJoin!!,
            visibility = request.visibility!!,
        )
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.LEADER], groupId = "groupId", allowManager = false)
    @PostMapping("/groups/{groupId}/discord-channel")
    fun createGroupDiscordChannel(
        @PathVariable groupId: Long,
        requester: Requester,
    ): CreateGroupDiscordChannelResponse {
        val groupDiscordChannel =
            groupDiscordChannelService.createDiscordChannel(
                groupId = groupId,
                requesterId = requester.userId,
            )

        return CreateGroupDiscordChannelResponse(
            id = groupDiscordChannel.id,
            groupId = groupDiscordChannel.groupId.toString(),
            discordChannelId = groupDiscordChannel.discordChannelId,
            createdAt = groupDiscordChannel.createdAt,
        )
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @PostMapping("/groups/{groupId}/discord-channel/members")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun addGroupDiscordChannelMember(
        @PathVariable groupId: Long,
        @Valid @RequestBody request: AddGroupDiscordChannelMemberRequest,
        requester: Requester,
    ) {
        groupDiscordChannelService.addMemberToDiscordChannel(
            groupId = groupId,
            memberId = request.memberId!!,
            requesterId = requester.userId,
        )
    }

    @Auth([UserRole.MANAGER])
    @PostMapping("/groups/{groupId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    fun addGroupMember(
        @PathVariable groupId: Long,
        @Valid @RequestBody request: com.sight.controllers.http.dto.AddGroupMemberRequest,
    ) {
        if (request.method == "GROUP_MATCHING") {
            groupMatchingService.addMemberToGroup(
                groupId = groupId,
                answerId = request.groupMatchingParams!!.answerId,
            )
        }
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.VIEWER], groupId = "groupId", allowManager = false)
    @PostMapping("/groups/{groupId}/bookmark")
    @ResponseStatus(HttpStatus.CREATED)
    fun addBookmark(
        @PathVariable groupId: Long,
        requester: Requester,
    ) {
        groupService.addBookmark(groupId, requester.userId)
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.VIEWER], groupId = "groupId", allowManager = false)
    @DeleteMapping("/groups/{groupId}/bookmark")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun cancelBookmark(
        @PathVariable groupId: Long,
        requester: Requester,
    ) {
        groupService.cancelBookmark(groupId, requester.userId)
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.LEADER], groupId = "groupId", allowManager = false)
    @PostMapping("/groups/{groupId}/portfolio")
    fun publishPortfolio(
        @PathVariable groupId: Long,
    ): PublishPortfolioResponse {
        val published = groupService.publishPortfolio(groupId)
        return PublishPortfolioResponse(published = published)
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.LEADER], groupId = "groupId", allowManager = false)
    @DeleteMapping("/groups/{groupId}/portfolio")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun cancelPortfolio(
        @PathVariable groupId: Long,
    ) {
        groupService.cancelPortfolio(groupId)
    }

    @Auth([UserRole.USER, UserRole.MANAGER])
    @GroupAuth([GroupPermission.LEADER], groupId = "groupId", allowManager = true)
    @PutMapping("/groups/{groupId}/status/progress")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun resumeGroupProgress(
        @PathVariable groupId: Long,
        requester: Requester,
    ) {
        groupService.resumeGroupProgress(groupId = groupId, requesterId = requester.userId)
    }

    @Auth([UserRole.MANAGER])
    @PostMapping("/groups")
    @ResponseStatus(HttpStatus.CREATED)
    fun createGroup(
        @Valid @RequestBody request: CreateGroupRequest,
    ): CreateGroupResponse {
        if (request.method == "GROUP_MATCHING") {
            val id =
                groupMatchingService.createGroupFromGroupMatching(
                    title = request.title,
                    answerIds = request.groupMatchingParams!!.answerIds,
                    leaderUserId = request.groupMatchingParams.leaderUserId,
                )
            return CreateGroupResponse(id.toString())
        }
        throw IllegalArgumentException("Unsupported method: ${request.method}")
    }
}
