package com.sight.controllers.http.dto

data class ListGroupRepositoryBranchesResponse(
    val branches: List<ListGroupRepositoryBranchResponse>,
)

data class ListGroupRepositoryBranchResponse(
    val name: String,
    val isDefault: Boolean,
)
