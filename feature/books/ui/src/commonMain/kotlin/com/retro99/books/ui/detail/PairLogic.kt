package com.retro99.books.ui.detail

import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.pairing.PairBook
import com.retro99.books.domain.pairing.PairMatch
import com.retro99.books.domain.pairing.PairState
import com.retro99.books.domain.pairing.rankPairCandidates
import com.retro99.books.ui.model.BookUiModel

/** What the Manage sheet shows for pairing an ebook with its audiobook. */
internal enum class PairRow { None, PairWithAudiobook, PairWithEbook, Narrated, Unavailable }

/** Only a library book that is an ebook alone or an audiobook alone (not a read-aloud) can be paired. */
internal fun pairRow(book: BookUiModel, hasPairer: Boolean, hasNarrated: Boolean): PairRow {
    if (book !is BookUiModel.LibraryBook || book.hasReadaloud) return PairRow.None
    val row = when {
        book.hasEbook && !book.hasAudiobook -> PairRow.PairWithAudiobook
        book.hasAudiobook && !book.hasEbook -> PairRow.PairWithEbook
        else -> return PairRow.None
    }
    return when {
        !hasPairer -> PairRow.Unavailable
        hasNarrated -> PairRow.Narrated
        else -> row
    }
}

/** Library books of the other kind (audiobooks for an ebook page, ebooks for an audiobook page), best match first. */
internal fun pairCandidates(target: BookUiModel, catalogue: List<BookDomainModel>): List<PairMatch> {
    val wantAudio = target.hasEbook
    val others = catalogue.filterIsInstance<BookDomainModel.LibraryBook>().filter { b ->
        val types = b.mediaResources.map { it.mediaType }
        "readaloud" !in types && (if (wantAudio) "audiobook" in types else "ebook" in types)
    }.map { PairBook(it.uuid, it.title, listOfNotNull(it.author)) }
    return rankPairCandidates(PairBook(target.uuid, target.title, target.authors), others)
}

internal fun pairPercent(working: PairState.Working): Int = (working.fraction.coerceIn(0f, 1f) * 100).toInt()

/** The job state when it concerns [bookId] (its ebook or its audiobook), else null. */
internal fun pairStateFor(state: PairState, bookId: String): PairState? = when (state) {
    PairState.Idle -> null
    is PairState.Working -> state.takeIf { it.ebookId == bookId || it.audioId == bookId }
    is PairState.Failed -> state.takeIf { it.ebookId == bookId || it.audioId == bookId }
    is PairState.Cancelled -> state.takeIf { it.ebookId == bookId || it.audioId == bookId }
    is PairState.Done -> state.takeIf { it.ebookId == bookId || it.audioId == bookId }
}
