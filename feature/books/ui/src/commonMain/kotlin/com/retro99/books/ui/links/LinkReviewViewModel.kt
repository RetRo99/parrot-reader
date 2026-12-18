package com.retro99.books.ui.links

import androidx.lifecycle.viewModelScope
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ProductOutcome
import com.retro99.analytics.api.UsageOperation
import com.retro99.analytics.api.UsageAction
import com.retro99.analytics.api.trackUsageOperation
import com.github.michaelbull.result.onFailure
import com.github.michaelbull.result.onSuccess
import com.github.michaelbull.result.getError
import com.retro99.base.ui.BaseViewModel
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.LinkSuggestion
import com.retro99.books.domain.model.links.repeatedLinkSource
import com.retro99.books.domain.usecase.DecideLinkUseCase
import com.retro99.books.domain.usecase.LinkBooksUseCase
import com.retro99.books.domain.usecase.ObserveBookLinksUseCase
import com.retro99.books.domain.usecase.ObserveLinkSuggestionsUseCase
import com.retro99.books.domain.usecase.UnlinkCopyUseCase
import com.retro99.books.ui.model.toUiModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided

/**
 * "Same book?": the user reviews suggested pairs. Nothing is linked unless they choose
 * Link, or "Link all confident matches".
 */
@KoinViewModel
class LinkReviewViewModel(
    @InjectedParam private val onBack: () -> Unit,
    @Provided private val observeLinkSuggestionsUseCase: ObserveLinkSuggestionsUseCase,
    @Provided private val linkBooksUseCase: LinkBooksUseCase,
    @Provided private val decideLinkUseCase: DecideLinkUseCase,
    @Provided private val observeBookLinksUseCase: ObserveBookLinksUseCase,
    @Provided private val unlinkCopyUseCase: UnlinkCopyUseCase,
    @Provided private val analytics: Analytics,
) : BaseViewModel<LinkReviewViewState, LinkReviewIntent>(
    LinkReviewViewState(),
) {
    private var suggestions: List<LinkSuggestion> = emptyList()
    private var reviewJob: Job? = null

    /** Set by the user's own Link, Skip or "Not the same book", so an empty list then means they're done. */
    private var hasActed = false

    /** The copy Undo takes out of the link Link just made. */
    private var undoCopy: CopyKey? = null

    /** While a Link runs, the emptied list may arrive before its Undo is offered. */
    private var isLinking = false
    private var isUndoing = false

    init {
        observeReview()
    }

    private fun observeReview() {
        reviewJob?.cancel()
        reviewJob = observeLinkSuggestionsUseCase.observeReview()
            .onEach { snapshot ->
                val current = snapshot.suggestions
                suggestions = current
                updateState { state ->
                    state.copy(
                        suggestions = current.map { suggestion -> suggestion.toUiModel() },
                        isLoading = false,
                        catalogueFailures = snapshot.failures,
                    )
                }
                leaveIfDone()
            }
            .launchIn(viewModelScope)
    }

    override fun onIntent(intent: LinkReviewIntent) {
        when (intent) {
            LinkReviewIntent.OnBackClicked -> onBack()
            LinkReviewIntent.OnRetry -> observeReview()
            LinkReviewIntent.OnUndoLinkClicked -> undoLink()
            LinkReviewIntent.OnUndoLinkTimedOut -> {
                undoCopy = null
                updateState { state -> state.copy(undoLinkTitle = null) }
                leaveIfDone()
            }
            is LinkReviewIntent.OnLinkClicked -> link(intent.pairKey)
            is LinkReviewIntent.OnNotSameBookClicked ->
                decide(intent.pairKey, LinkDecisionType.Never)
            is LinkReviewIntent.OnSkipClicked -> decide(intent.pairKey, LinkDecisionType.Skip)
            LinkReviewIntent.OnLinkAllConfidentClicked -> linkAllConfident()
            LinkReviewIntent.OnMessageDismissed -> {
                updateState { state ->
                    state.copy(linkedCount = null, sameSourceError = null, error = null, bulkFailures = emptyList())
                }
                leaveIfDone()
            }
        }
    }

    /**
     * Nothing left to review after the user's own action: back where they came from, as the
     * picker does after a link, instead of an empty screen. A message still showing goes first.
     */
    private fun leaveIfDone() {
        val state = viewState.value
        if (!hasActed || isLinking || isUndoing || suggestions.isNotEmpty() || state.linkedCount != null || state.error != null ||
            state.sameSourceError != null || state.undoLinkTitle != null) return
        hasActed = false
        onBack()
    }

    private fun link(pairKey: String) {
        val suggestion = suggestion(pairKey) ?: return
        hasActed = true
        isLinking = true
        viewModelScope.launch {
            // Undo takes out the copy that wasn't linked before, so an older link stays as it was.
            // When both copies were already in links, Same book merges two links, which no single unlink can split back: no Undo then.
            val linkedBefore = observeBookLinksUseCase().first().flatMap { link -> link.members }.toSet()
            val added = listOf(suggestion.second.key, suggestion.first.key).firstOrNull { key -> key !in linkedBefore }
            analytics.trackUsageOperation(
                UsageOperation.Link, UsageAction.SuggestedLink, "link_review",
                outcome = { if (it.isOk) ProductOutcome.Succeeded else ProductOutcome.Failed },
            ) { linkBooksUseCase(suggestion.first.key, suggestion.second.key) }.also { isLinking = false }.onSuccess {
                if (added == null) return@onSuccess leaveIfDone()
                undoCopy = added
                updateState { state -> state.copy(undoLinkTitle = suggestion.first.title, undoLinkCount = state.undoLinkCount + 1) }
            }.onFailure { error ->
                val source = error.repeatedLinkSource()
                updateState { state ->
                    state.copy(sameSourceError = source, error = error.takeIf { source == null })
                }
            }
        }
    }

    /** Undo of Link: the pair goes back to the list, with no "never" decision. */
    private fun undoLink() {
        val copy = undoCopy ?: return
        undoCopy = null
        // A refresh before the unlink lands must not leave the screen and cancel it.
        isUndoing = true
        updateState { state -> state.copy(undoLinkTitle = null) }
        viewModelScope.launch {
            analytics.trackUsageOperation(
                UsageOperation.Link, UsageAction.Unlink, "link_review",
                outcome = { if (it.isOk) ProductOutcome.Succeeded else ProductOutcome.Failed },
            ) { unlinkCopyUseCase(copy, blockSuggestions = false) }.also { isUndoing = false }
                .onFailure { error -> updateState { state -> state.copy(error = error) } }
        }
    }

    private fun decide(pairKey: String, decision: LinkDecisionType) {
        val suggestion = suggestion(pairKey) ?: return
        hasActed = true
        viewModelScope.launch {
            analytics.trackUsageOperation(
                UsageOperation.Link, if (decision == LinkDecisionType.Never) UsageAction.Reject else UsageAction.Skip, "link_review",
                outcome = { if (it.isOk) ProductOutcome.Succeeded else ProductOutcome.Failed },
            ) { decideLinkUseCase(suggestion.first.key, suggestion.second.key, decision) }
                .onFailure { error -> updateState { state -> state.copy(error = error) } }
        }
    }

    /** Links verified ISBN matches sequentially, reporting every failed pair. */
    private fun linkAllConfident() {
        val confident = suggestions.filter { suggestion -> suggestion.isConfident }
        if (confident.isEmpty()) return
        // Not done until its "N linked" message has been seen: it may empty the list first.
        hasActed = false
        viewModelScope.launch {
            val failures = mutableListOf<BulkLinkFailure>()
            // One at a time: an earlier link can make a later one invalid (a source would
            // repeat). Keep the reason for each pair rather than silently dropping it.
            val linkedCount = analytics.trackUsageOperation(
                UsageOperation.Link, UsageAction.BulkLink, "link_review", confident.size,
                outcome = { count -> when (count) {
                    confident.size -> ProductOutcome.Succeeded
                    0 -> ProductOutcome.Failed
                    else -> ProductOutcome.Partial
                } },
            ) {
                confident.count { suggestion ->
                    val result = linkBooksUseCase(suggestion.first.key, suggestion.second.key)
                    result.getError()?.let { error ->
                        failures += BulkLinkFailure(
                            suggestion.first.title,
                            suggestion.second.title,
                            error.repeatedLinkSource(),
                        )
                    }
                    result.isOk
                }
            }
            updateState { state -> state.copy(linkedCount = linkedCount, bulkFailures = failures) }
            hasActed = true
        }
    }

    private fun suggestion(pairKey: String): LinkSuggestion? =
        suggestions.firstOrNull { suggestion -> suggestion.pairKey == pairKey }
}
