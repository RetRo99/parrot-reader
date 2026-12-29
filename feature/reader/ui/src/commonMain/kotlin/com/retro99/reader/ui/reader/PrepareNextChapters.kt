package com.retro99.reader.ui.reader

/**
 * Which chapters the Contents card's "Prepare next 3" queues.
 *
 * The design: "queues the 3 spine chapters after the current one that aren't ready with the
 * current settings; hidden when none are left or the book uses recorded narration."
 *
 * Two things follow from "spine". The choice is made over the **reading order** and not over
 * the table of contents, because several contents entries can share one XHTML file and it is
 * the file that gets prepared (plan decision 8); and the reading order is the book's own
 * order, so "the next chapters" means ahead of where you are and never wraps round to the
 * beginning.
 *
 * "Hidden" is this returning nothing. The card asks the chooser what pressing the button
 * would do, and draws itself only if the answer is not empty — so the user is never offered
 * a button that would queue nothing. Already queued chapters occupy their slots in the group.
 */

/** How many chapters "Prepare next 3" queues, and the number in its own label. */
const val PREPARE_NEXT_CHAPTER_COUNT = 3

/** One chapter of the reading order, as the chooser needs to see it. */
data class PrepareNextCandidate(
    val href: String,
    /** Already prepared, with the voice and settings in force now. */
    val isReady: Boolean = false,
    /** Already preparing or already waiting: the user has asked for this one. */
    val isQueued: Boolean = false,
    /**
     * Whether the reader could read this chapter at all. False for a document that is not
     * well-formed XML, which is the parity gate's one remaining refusal
     * ([com.retro99.reader.ui.navigator.HeadlessChapterTrust]). The queue would drop such a
     * chapter with a reason, so spending one of the three on it would quietly give the user
     * two chapters when they asked for three.
     */
    val canBePrepared: Boolean = true,
)

/**
 * How many forward chapters are worth reading the bytes of to decide whether the reader
 * could read them. Four times what the card queues: a book would need a dozen unreadable
 * chapters in a row before the card offered fewer than three, and no book in the parity
 * corpus has two.
 */
const val PREPARE_AHEAD_TRUST_WINDOW = PREPARE_NEXT_CHAPTER_COUNT * 4

/**
 * What the reader screen knows about each chapter of the open book, in the shape
 * [chooseNextChaptersToPrepare] wants it.
 *
 * Each set may spell an href in its own way — the prepared store keys by the comparison
 * form, a contents entry can carry a fragment — so membership is decided in that form. The
 * href handed back is the reading order's own spelling, because that is the one the queue
 * will be asked for.
 */
fun prepareAheadCandidates(
    readingOrder: List<String>,
    readyHrefs: Set<String>,
    queuedHrefs: Set<String>,
    unreadableHrefs: Set<String>,
): List<PrepareNextCandidate> {
    val ready = readyHrefs.mapTo(mutableSetOf(), ::normaliseTocHref)
    val queued = queuedHrefs.mapTo(mutableSetOf(), ::normaliseTocHref)
    val unreadable = unreadableHrefs.mapTo(mutableSetOf(), ::normaliseTocHref)
    return readingOrder.map { href ->
        val key = normaliseTocHref(href)
        PrepareNextCandidate(
            href = href,
            isReady = key in ready,
            isQueued = key in queued,
            canBePrepared = key !in unreadable,
        )
    }
}

/**
 * The hrefs to queue, in reading order, at most [limit] of them. Empty means the card is
 * hidden.
 *
 * [currentHref] may carry a fragment, as a contents entry does; it is matched against the
 * reading order in the comparison form, because the file is what gets prepared. A
 * [currentHref] that is null, or that the reading order does not hold, starts the choice at
 * the beginning of the book rather than offering nothing: Contents can be opened before the
 * reader has settled on a resource.
 */
fun chooseNextChaptersToPrepare(
    readingOrder: List<PrepareNextCandidate>,
    currentHref: String?,
    usesRecordedNarration: Boolean = false,
    limit: Int = PREPARE_NEXT_CHAPTER_COUNT,
): List<String> {
    // A book with recorded narration has its own audio: there is nothing to prepare.
    if (usesRecordedNarration) return emptyList()
    val current = currentHref?.let(::normaliseTocHref)
    val currentIndex = readingOrder.indexOfFirst { chapter ->
        normaliseTocHref(chapter.href) == current
    }
    return readingOrder
        .drop(currentIndex + 1)
        .filter { chapter -> !chapter.isReady && chapter.canBePrepared }
        .take(limit)
        .filterNot(PrepareNextCandidate::isQueued)
        .map { chapter -> chapter.href }
}

internal fun ReaderViewState.prepareAheadQueuedHrefs(): Set<String> =
    preparedChapterStatuses.filterValues { status ->
        status is PreparedChapterStatus.Queued || status is PreparedChapterStatus.Preparing
    }.keys + chapterAudioQueue.filter { entry -> entry.bookId == bookUuid }.map { entry -> entry.chapterHref }


/** The live offer applies to the immediate next resource, even when it is already prepared. */
internal fun chapterAfter(readingOrder: List<String>, currentHref: String): String? {
    val current = normaliseTocHref(currentHref)
    val index = readingOrder.indexOfFirst { normaliseTocHref(it) == current }
    return if (index >= 0) readingOrder.getOrNull(index + 1) else null
}

internal fun PreparedChapterStatus?.canOfferPreparation(): Boolean =
    this == null || this is PreparedChapterStatus.PartlyReady
