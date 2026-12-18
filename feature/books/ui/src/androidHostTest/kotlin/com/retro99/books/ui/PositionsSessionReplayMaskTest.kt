package com.retro99.books.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Session replay is a screenshot (owner, 2026-11-18: every text and image is hidden). A reading position
 * shows the chapter's title and a sentence of the book: the Positions cards and the book page's positions line carry
 * the mask as a second layer. The conflict dialog is a window of its own that is recorded; its text is hidden by the
 * SDK's text switch.
 */
class PositionsSessionReplayMaskTest {
    private fun source(path: String) = File("src/commonMain/kotlin/com/retro99/books/ui/$path").readText()

    @Test
    fun thePositionCardWithItsChapterAndSentenceIsMasked() {
        assertTrue(".noSessionReplay()" in source("positions/PositionCard.kt"))
    }

    @Test
    fun theBookPagePositionsLineWithItsChapterIsMasked() {
        assertTrue("noSessionReplay()" in source("detail/BookDetailPositionsRow.kt"))
    }
}
