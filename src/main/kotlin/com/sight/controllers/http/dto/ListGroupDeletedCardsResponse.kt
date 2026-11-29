package com.sight.controllers.http.dto

import com.sight.service.DeletedCardListResult
import java.time.Instant

data class ListGroupDeletedCardResponse(
    val id: String,
    val title: String,
    val authorName: String,
    val recordCount: Long,
    val createdAt: Instant,
    val deletedAt: Instant,
)

data class ListGroupDeletedCardsResponse(
    val page: Int,
    val totalCount: Long,
    val receivedCount: Int,
    val cards: List<ListGroupDeletedCardResponse>,
) {
    companion object {
        fun from(result: DeletedCardListResult): ListGroupDeletedCardsResponse =
            ListGroupDeletedCardsResponse(
                page = result.page,
                totalCount = result.totalCount,
                receivedCount = result.receivedCount,
                cards =
                    result.cards.map {
                        ListGroupDeletedCardResponse(
                            id = it.id.toString(),
                            title = it.title,
                            authorName = it.authorName,
                            recordCount = it.recordCount,
                            createdAt = it.createdAt,
                            deletedAt = it.deletedAt,
                        )
                    },
            )
    }
}
