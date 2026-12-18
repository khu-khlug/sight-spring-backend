package com.sight.controllers.http.dto

data class ListGroupRepositoryCommitsResponse(
    val page: Int,
    val receivedCount: Int,
    val hasMore: Boolean,
    val commits: List<ListGroupRepositoryCommitResponse>,
)

data class ListGroupRepositoryCommitResponse(
    val sha: String,
    val message: String,
)
