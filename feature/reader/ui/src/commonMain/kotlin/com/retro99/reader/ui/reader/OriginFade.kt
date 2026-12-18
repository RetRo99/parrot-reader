package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.PositionUiModel

/**
 * The "Back to where I was" pill fades after three real page changes, counted from where the book is,
 * not from which button or gesture moved it (a swipe, a scroll, a volume key, a tap and read aloud turning the
 * page all count; the voice moving on is the person moving on).
 * Nothing counts until the book arrives at the jump's target ([landed]): the place reported before that is the
 * old place still in flight. That arrival is the base the first change is measured from, and counts for nothing.
 * If the landing never matches, the third place reported takes its place as the base ([ORIGIN_FADE_AWAIT]).
 * A reflow (a layout setting, a rotation, a new window size) repaginates the book: the place after it is a new
 * base, not a change. Coming back to the origin after at least one change clears it too.
 * A new origin, even one equal to the old, is a new [generation] and starts afresh.
 */
internal data class OriginFade(
    val origin: PositionUiModel? = null,
    val generation: Int = 0,
    val reference: PositionUiModel? = null,
    val referencePage: Int? = null,
    val referencePages: Int? = null,
    val turns: Int = 0,
    val cleared: Boolean = false,
    /** A reflow was announced (settings changed): the next place is a new base. */
    val rebase: Boolean = false,
    /** Places reported while the landing was awaited; at [ORIGIN_FADE_AWAIT] the current one becomes the base anyway. */
    val awaited: Int = 0,
)

internal const val ORIGIN_FADE_TURNS = 3

/** A landing test that has not matched after this many places is wrong (spelling, same chapter): take the base anyway. */
internal const val ORIGIN_FADE_AWAIT = 3

/** The layout changed: the next place is a new base, not a change. */
internal fun OriginFade.rebased(): OriginFade = if (reference != null && !cleared) copy(rebase = true) else this

/**
 * [chapterPage] and [chapterPages] are the reader's own page and page count for the chapter, when it knows them.
 * [landed] says whether [now] is the arrival at the jump's target (true when nothing is awaited).
 */
internal fun OriginFade.next(
    origin: PositionUiModel?,
    generation: Int,
    now: PositionUiModel,
    chapterPage: Int? = null,
    chapterPages: Int? = null,
    landed: Boolean = true,
): OriginFade {
    if (origin == null) return OriginFade()
    val fade = if (generation != this.generation) OriginFade(origin = origin, generation = generation) else this
    val reference = fade.reference
        ?: return if (landed || fade.awaited + 1 >= ORIGIN_FADE_AWAIT) {
            fade.copy(reference = now, referencePage = chapterPage, referencePages = chapterPages)
        } else {
            fade.copy(awaited = fade.awaited + 1)
        }
    if (fade.cleared) return fade
    val sameFile = reference.href.substringBefore('#') == now.href.substringBefore('#')
    val repaginated = sameFile && fade.referencePages != null && chapterPages != null && fade.referencePages != chapterPages
    if (fade.rebase || repaginated) {
        return fade.copy(reference = now, referencePage = chapterPage, referencePages = chapterPages, rebase = false)
    }
    if (!pageChanged(reference, fade.referencePage, now, chapterPage)) return fade
    val turns = fade.turns + 1
    // Back on the origin's page after leaving it (turns > 0 so a landing on that page keeps the pill).
    val home = !pageChanged(origin, null, now, null)
    return fade.copy(
        reference = now, referencePage = chapterPage, referencePages = chapterPages,
        turns = turns, cleared = turns >= ORIGIN_FADE_TURNS || home,
    )
}

/**
 * A different page: another chapter file, another chapter page when known, or a position (a page in a PDF) apart;
 * without positions, a hundredth of the chapter. Scroll mode counts the same way: a position is about a page and a
 * half of text (device: 357 positions for 489 pages), so a scroll of a position or more is one change.
 */
internal fun pageChanged(from: PositionUiModel, fromPage: Int?, to: PositionUiModel, toPage: Int?): Boolean {
    if (from.href.substringBefore('#') != to.href.substringBefore('#')) return true
    // The chapter page the reader shows is the truest "page" (a position can span more than one screen). Scroll mode
    // reports one page for the whole chapter, so equal pages say nothing and the position decides.
    if (fromPage != null && toPage != null && fromPage != toPage) return true
    val a = from.position
    val b = to.position
    if (a != null && b != null) return kotlin.math.abs(a - b) >= 1
    val x = from.progression ?: return false
    val y = to.progression ?: return false
    return kotlin.math.abs(x - y) >= 0.01
}

/** The pill's close (x): drops the origin and moves nothing, the position stays where it is. */
internal fun ReaderViewState.withoutOrigin(search: Boolean): ReaderViewState =
    if (search) copy(searchOrigin = null) else copy(jumpOrigin = null)
