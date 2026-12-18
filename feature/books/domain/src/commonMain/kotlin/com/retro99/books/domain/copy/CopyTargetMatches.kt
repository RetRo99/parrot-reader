package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.LinkSuggestion
import com.retro99.books.domain.usecase.ObserveLinkSuggestionsUseCase
import kotlinx.coroutines.flow.first
import org.koin.core.annotation.Single

/** Duplicate rule 3: books on other sources that may be the same book. */
fun interface CopyTargetMatches {
    suspend fun suggestions(): List<LinkSuggestion>
}

@Single(binds = [CopyTargetMatches::class])
class LinkSuggestionCopyTargetMatches(
    // Lazy: the suggestions reach every server's reader; asked only when a copy starts.
    private val observeSuggestions: Lazy<ObserveLinkSuggestionsUseCase>,
) : CopyTargetMatches {
    override suspend fun suggestions(): List<LinkSuggestion> = observeSuggestions.value().first()
}
