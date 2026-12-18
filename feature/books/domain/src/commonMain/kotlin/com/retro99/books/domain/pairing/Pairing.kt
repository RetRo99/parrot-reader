package com.retro99.books.domain.pairing

import kotlin.math.ceil

/** A library book as the picker sees it. */
data class PairBook(val id: String, val title: String, val authors: List<String> = emptyList())

/** [likely] is set when title (and author, where both have one) say this is the same book. */
data class PairMatch(val book: PairBook, val score: Float, val likely: Boolean)

/** Candidates for [target], the likely ones first (best score first), the rest by title; [target] itself never. */
fun rankPairCandidates(target: PairBook, candidates: List<PairBook>): List<PairMatch> {
    val matches = candidates.filter { it.id != target.id }.map { c ->
        val title = jaccard(titleWords(target.title), titleWords(c.title))
        val authors = if (target.authors.isEmpty() || c.authors.isEmpty()) null else jaccard(nameWords(target.authors), nameWords(c.authors))
        // Without an author on one side the title decides alone; with both, a clashing author pulls a title match below "likely".
        val score = if (authors == null) title else 0.7f * title + 0.3f * authors
        PairMatch(c, score, score >= LIKELY && title >= LIKELY)
    }
    return matches.filter { it.likely }.sortedByDescending { it.score } + matches.filter { !it.likely }.sortedBy { it.book.title.lowercase() }
}

private const val LIKELY = 0.6f

// shortcut: letters are lower-cased as they are (no accent folding), so "Café" and "Cafe" differ; upgrade if the picker misses real pairs.
private fun words(text: String): Set<String> = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()

private fun titleWords(title: String): Set<String> = words(title.substringBefore(':')) - setOf("the", "a", "an")

private fun nameWords(authors: List<String>): Set<String> = authors.flatMap { words(it) }.toSet()

private fun jaccard(a: Set<String>, b: Set<String>): Float =
    if (a.isEmpty() || b.isEmpty()) 0f else a.intersect(b).size.toFloat() / a.union(b).size

/** What pairing needs, shown before it starts. Sizes are bytes. */
data class PairEstimate(
    val audioMs: Long,
    val minutesOpen: Int,
    val minutesLocked: Int,
    val modelBytes: Long,
    val keptBytes: Long,
    val neededBytes: Long,
    val freeBytes: Long,
) {
    val enoughSpace: Boolean get() = freeBytes >= neededBytes
}

/**
 * About 3 minutes per audio hour with Parrot open and up to 11 locked (Samsung S24, Pocahontas 107 min: 5.1 and 18.8 min).
 * The peak holds the model, an audio download if there is one, the narrated edition (audio and ebook) and its imported copy.
 */
fun pairEstimate(audioMs: Long, audioBytes: Long, ebookBytes: Long, modelBytesMissing: Long, downloadBytes: Long, freeBytes: Long): PairEstimate {
    val hours = audioMs / 3_600_000.0
    return PairEstimate(
        audioMs = audioMs,
        minutesOpen = ceil(hours * 3).toInt().coerceAtLeast(1),
        minutesLocked = ceil(hours * 11).toInt().coerceAtLeast(1),
        modelBytes = modelBytesMissing,
        keptBytes = modelBytesMissing + audioBytes + ebookBytes,
        neededBytes = modelBytesMissing + downloadBytes + 2 * (audioBytes + ebookBytes),
        freeBytes = freeBytes,
    )
}

/** The estimate for a resumed pairing: the minutes cover only the audio after the first [doneMs] (the speech checkpoint); the disk numbers stay whole. */
fun resumeEstimate(full: PairEstimate, doneMs: Long): PairEstimate {
    val left = pairEstimate((full.audioMs - doneMs).coerceAtLeast(0), 0, 0, 0, 0, 0)
    return full.copy(minutesOpen = left.minutesOpen, minutesLocked = left.minutesLocked)
}

enum class PairStage { Model, Audio, Speech, Build, Import }

enum class PairFailure { ModelDownload, NoSpace, NotSameBook, AudioUnreadable, EbookMissing, Failed }

sealed interface PairState {
    data object Idle : PairState
    data class Working(val pairId: String, val ebookId: String, val audioId: String, val stage: PairStage, val fraction: Float) : PairState
    data class Failed(val pairId: String, val ebookId: String, val audioId: String, val reason: PairFailure) : PairState
    data class Cancelled(val pairId: String, val ebookId: String, val audioId: String) : PairState
    data class Done(val pairId: String, val ebookId: String, val audioId: String, val narratedBookId: String, val narratedTitle: String = "") : PairState
}

sealed interface PairEvent {
    data class Start(val pairId: String, val ebookId: String, val audioId: String) : PairEvent
    data class Progress(val stage: PairStage, val fraction: Float) : PairEvent
    data class Fail(val reason: PairFailure) : PairEvent
    data object Cancel : PairEvent
    data class Finish(val narratedBookId: String, val narratedTitle: String = "") : PairEvent
    data object Dismiss : PairEvent
}

fun PairState.reduce(event: PairEvent): PairState = when (event) {
    is PairEvent.Start -> if (this is PairState.Working) this else PairState.Working(event.pairId, event.ebookId, event.audioId, PairStage.Model, 0f)
    is PairEvent.Progress -> if (this is PairState.Working && event.stage >= stage) copy(stage = event.stage, fraction = event.fraction.coerceIn(0f, 1f)) else this
    is PairEvent.Fail -> if (this is PairState.Working) PairState.Failed(pairId, ebookId, audioId, event.reason) else this
    PairEvent.Cancel -> if (this is PairState.Working) PairState.Cancelled(pairId, ebookId, audioId) else this
    // A stop that came too late (the edition was already being imported) still ends as the edition it made.
    is PairEvent.Finish -> when (this) {
        is PairState.Working -> PairState.Done(pairId, ebookId, audioId, event.narratedBookId, event.narratedTitle)
        is PairState.Cancelled -> PairState.Done(pairId, ebookId, audioId, event.narratedBookId, event.narratedTitle)
        else -> this
    }
    PairEvent.Dismiss -> if (this is PairState.Working) this else PairState.Idle
}
