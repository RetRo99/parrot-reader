package com.retro99.books.ui.links

import com.retro99.base.result.AppError
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.ui.model.LinkSuggestionUiModel

data class LinkReviewViewState(
    val suggestions: List<LinkSuggestionUiModel> = emptyList(),
    val isLoading: Boolean = true,
    /** How many books "Link all confident matches" just linked. Null when it hasn't run. */
    val linkedCount: Int? = null,
    /** Set when a link failed because both books come from this source. */
    val sameSourceError: CopySource? = null,
    val error: AppError? = null,
    val bulkFailures: List<BulkLinkFailure> = emptyList(),
    val catalogueFailures: Map<String, AppError> = emptyMap(),
    /** The title of the book Link just linked, while its Undo is offered. */
    val undoLinkTitle: String? = null,
    /** Counts each Same book, so a second one restarts the Undo timer. */
    val undoLinkCount: Int = 0,
) {
    val confidentCount: Int
        get() = suggestions.count { suggestion -> suggestion.isConfident }
}

data class BulkLinkFailure(val firstTitle: String, val secondTitle: String, val repeatedSource: CopySource?)
