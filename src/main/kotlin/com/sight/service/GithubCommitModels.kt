package com.sight.service

data class CommitSummary(
    val sha: String,
    val message: String,
    val treeSha: String,
)

data class CommitPage(
    val hasNext: Boolean,
    val commits: List<CommitSummary>,
)
