package com.retro99.reader.ui.navigator

/** What the iPhone's land does next with the place it is going to (QA-BUG-0165, QA-BUG-0172). */
enum class LandNext {
    /** Keep the place as it is: the page is still loading, or nothing failed. */
    KEEP,

    /** Search again without the element: the words were not found inside it on the loaded page. */
    DROP_SELECTOR,

    /** The id is not in the chapter: go to the chapter's start, not the end Readium opens a move back into a file on. */
    CHAPTER_START,
}

/**
 * Decides from what was seen on the page, never from how long it took: a chapter that is slow to load
 * keeps its selector and its id. [resourceShown] means the page is loaded: shown and its layout settled
 * (a search made while it lays out again can find nothing). [idPresent] is null when the id was not looked for.
 */
fun landNext(resourceShown: Boolean, goSucceeded: Boolean, hasSelector: Boolean, hasId: Boolean, idPresent: Boolean?): LandNext = when {
    !resourceShown -> LandNext.KEEP
    hasId && idPresent == false -> LandNext.CHAPTER_START
    !goSucceeded && hasSelector -> LandNext.DROP_SELECTOR
    else -> LandNext.KEEP
}

/**
 * What land does when every try to go there failed (about 50, five seconds): a link with an id ends at the
 * chapter start rather than doing nothing; a place without one stays where it is.
 */
fun landAfterRetries(hasId: Boolean): LandNext = if (hasId) LandNext.CHAPTER_START else LandNext.KEEP
