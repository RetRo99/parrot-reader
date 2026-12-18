package com.retro99.books.domain

import com.retro99.base.progressPercentOf
import kotlin.time.Instant

/** Never opened, opened and not finished, or finished: see [BookFinish.state]. */
enum class BookReadingState { NotStarted, Started, Finished }

/** The one rule for "finished" and "started"; every screen that shows either calls it. */
object BookFinish {
    /** With no known length, progress at or past this counts as finished. */
    const val PROGRESSION = 0.98

    /** At most this many words left after the saved position: finished by reading (owner, 2026-10-24). */
    const val WORDS_LEFT = 1_500L

    /** A short story's line instead, when smaller: this share of its story words (overseer, 2026-10-24). */
    const val STORY_SHARE = 0.2

    /** Fewer story words than this, and no Gutenberg back matter, is mostly pictures: the length counts as unknown (overseer, 2026-10-24). */
    const val MIN_STORY_WORDS = 1_000L

    /**
     * The saved position reached the end of the copy: words left ((1 - progression) x [BookLength.words],
     * less its back matter) at most [WORDS_LEFT] or [STORY_SHARE] of the story, whichever is smaller;
     * with pages only, the last page; with neither, [PROGRESSION]. Back matter as long as the book
     * leaves no story, so the words are not known; so does a story under [MIN_STORY_WORDS] without
     * back matter (a picture book's front matter). Progression is clamped to 0..1.
     * A position at 0 is not past anything, so a short book is not finished the moment it opens.
     */
    fun reached(progression: Double?, length: BookLength?): Boolean {
        val at = progression?.coerceIn(0.0, 1.0) ?: return false
        val words = length?.words ?: 0
        val backMatter = length?.backMatterWords ?: 0
        val story = words - backMatter
        val pages = length?.pages?.takeIf { it > 0 }
        return when {
            // Half a word of slack: a position saved as 1 - 1,500 / words must not miss by rounding.
            words > 0 && story > 0 && (story >= MIN_STORY_WORDS || backMatter > 0) ->
                at > 0.0 && (1.0 - at) * words - backMatter <= minOf(WORDS_LEFT.toDouble(), STORY_SHARE * story) + 0.5
            // A PDF saves (page - 1) / pages and a comic index / (pages - 1): both reach this on the last page only.
            pages != null -> at >= (pages - 1).toDouble() / pages - 1e-9
            else -> at >= PROGRESSION
        }
    }

    /**
     * The later of the book's latest hand mark and the reading of its saved position that [reached]
     * the end ([positionAtMillis]: when that position was read; at the same time, finished wins).
     * With no mark, [reached]; with no time for the position, the mark. "Unread at 0" is what Undo
     * writes for "no mark", so it is no mark here too. [length]: the shown copy's.
     */
    fun isFinished(progression: Double?, mark: BookFinishMark?, positionAtMillis: Long? = null, length: BookLength? = null): Boolean {
        val reached = reached(progression, length)
        val hand = mark?.takeUnless { !it.finished && it.atMillis == 0L } ?: return reached
        return hand.finished || (reached && positionAtMillis != null && positionAtMillis >= hand.atMillis)
    }

    /**
     * Started means the reader moved past the first page: a book opened and left at 0% stays Not started
     * (QA-BUG-0193; owner: "fix all"). [opened] is kept for callers and no longer decides.
     */
    fun state(
        progression: Double?,
        mark: BookFinishMark?,
        opened: Boolean,
        positionAtMillis: Long? = null,
        length: BookLength? = null,
    ): BookReadingState = when {
        isFinished(progression, mark, positionAtMillis, length) -> BookReadingState.Finished
        (progression ?: 0.0) > 0.0 -> BookReadingState.Started
        else -> BookReadingState.NotStarted
    }

    /**
     * The shown reading percent (0..1) of [progression] (raw, as saved): the story's share, with
     * the stored back matter (a Gutenberg licence) left out, so the last story page shows 100%:
     * min(1, progression x words / (words - backMatterWords)). Without stored back matter, or with
     * no story left, the raw progression. Only for showing: saved positions, sync, the slider and
     * [reached] stay raw (owner, 2026-10-24).
     */
    fun storyProgression(progression: Double?, length: BookLength?): Double? {
        val at = progression ?: return null
        val words = length?.words ?: return at
        val backMatter = length.backMatterWords
        if (backMatter <= 0 || words - backMatter <= 0) return at
        return minOf(1.0, at * words / (words - backMatter))
    }

    /**
     * The percent every surface shows for [progression] (raw, as saved): [storyProgression]
     * floored by [progressPercentOf], so the reader footer, library, cards and prompts agree.
     */
    fun shownPercent(progression: Double?, length: BookLength?): Int =
        progressPercentOf(storyProgression(progression, length))

    /** When a saved position's reading happened, in epoch millis. */
    fun positionMillis(observedAt: String?, timestamp: Long?, updatedAt: String?): Long? =
        observedAt?.let { Instant.parseOrNull(it) }?.toEpochMilliseconds()
            ?: timestamp
            ?: updatedAt?.let { Instant.parseOrNull(it) }?.toEpochMilliseconds()
}
