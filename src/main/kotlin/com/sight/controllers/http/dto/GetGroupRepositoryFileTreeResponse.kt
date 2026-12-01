package com.sight.controllers.http.dto

data class GetGroupRepositoryFileTreeResponse(
    val commitSha: String,
    val truncated: Boolean,
    val entries: List<GroupRepositoryFileTreeEntryResponse>,
)

data class GroupRepositoryFileTreeEntryResponse(
    val path: String,
    val type: String,
    val rawUrl: String?,
)
