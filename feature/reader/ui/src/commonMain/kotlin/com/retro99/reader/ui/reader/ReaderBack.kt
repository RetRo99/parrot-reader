package com.retro99.reader.ui.reader

/**
 * What the system Back does in the reader. An open Listening sheet takes it first: Android can call the reader's own back
 * handler before the sheet's when the sheet opened while the reader was still opening (QA-BUG-0105), and Back then left the
 * reader with the sheet still up.
 */
internal fun systemBackClosesListenSheet(state: ReaderViewState): Boolean = state.isListenSheetVisible

/** The system Back: the Listening sheet closes first when it is open, then the Book panel (R3), else the reader (QA-BUG-0105). */
internal fun systemBack(state: ReaderViewState, closeListenSheet: () -> Unit, closeBookPanel: () -> Unit, closeReader: () -> Unit) {
    when {
        systemBackClosesListenSheet(state) -> closeListenSheet()
        state.isBookSearchVisible || state.isContentsVisible -> closeBookPanel()
        else -> closeReader()
    }
}
