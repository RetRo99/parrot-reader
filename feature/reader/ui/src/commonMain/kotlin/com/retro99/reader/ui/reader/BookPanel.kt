package com.retro99.reader.ui.reader

/** The Book panel's tabs (R3): Contents, Marks (bookmarks, highlights, notes) and Search in one panel. */
enum class BookTab { CONTENTS, MARKS, SEARCH }

/** The tab the Book panel shows, or null while it is closed. */
internal val ReaderViewState.bookTab: BookTab?
    get() = when {
        isBookSearchVisible -> BookTab.SEARCH
        isContentsVisible -> if (contentsTab == ContentsTab.SAVED) BookTab.MARKS else BookTab.CONTENTS
        else -> null
    }

/** The panel opened (when closed) on [tab], or switched to it: one panel, so only that tab's flags stay on. */
internal fun ReaderViewState.selectingBookTab(tab: BookTab): ReaderViewState = when (tab) {
    BookTab.CONTENTS -> copy(isContentsVisible = true, contentsTab = ContentsTab.CHAPTERS, isBookSearchVisible = false)
    BookTab.MARKS -> copy(isContentsVisible = true, contentsTab = ContentsTab.SAVED, isBookSearchVisible = false)
    BookTab.SEARCH -> copy(isContentsVisible = false, isBookSearchVisible = true)
}

/**
 * Whether the "Back to listening" pill shows: [pillWanted] says the page is away from the voice, and [noticeShowing] is the
 * "Back where the voice paused" notice, which owns the moment (R3 plan).
 */
internal fun backToListeningShown(pillWanted: Boolean, noticeShowing: Boolean): Boolean = pillWanted && !noticeShowing

/** Whether the pill is drawn right now: wanted, settled after the follower's own page turns, and no notice up. */
internal fun backToListeningDrawn(pillWanted: Boolean, settled: Boolean, noticeShowing: Boolean): Boolean =
    settled && backToListeningShown(pillWanted, noticeShowing)

/** The mini player's "Back to the voice" button shows exactly when the pill is not drawn. */
internal fun miniPlayerOffersBackToVoice(awayFromVoice: Boolean, pillDrawn: Boolean): Boolean = awayFromVoice && !pillDrawn

/**
 * How much of the sheet's height the Book panel takes: all of it on a phone held upright (compact width), where it replaces the
 * separate sheets, and today's 0.88 on wider windows (side panels are R5). Docked beside the page it fills its column.
 * Every tab uses the one fraction, so switching tabs never resizes the panel.
 */
internal fun bookPanelHeightFraction(compactWidth: Boolean, docked: Boolean): Float = if (docked || compactWidth) 1f else 0.88f

/**
 * Whether the "Back to where I was" pill shows: not while the return chip is on screen with a way back, which does the same job
 * (QA-BUG-0821). With the controls down, or no history to offer, the pill stays.
 */
internal fun backToOriginShown(origin: com.retro99.reader.ui.model.PositionUiModel?, history: ReturnHistory, chipsVisible: Boolean): Boolean =
    origin != null && !(chipsVisible && history.backTarget != null)
