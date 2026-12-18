@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.bridge.EpubReaderBridge
import com.retro99.reader.ui.bridge.WebEpubReaderBridge
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.reader.jsRightToLeft
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

// The open book's position count, from the list reader-glue.mjs keeps; -1 before a book is open.
private fun jsPositionCount(): Int = js("(globalThis.parrotReader?.positions?.length ?? -1)")

/** The reader glue's note of whether the last press on the page was a finger's. */
private fun jsLastPressByFinger(): Boolean = js("!!(globalThis.parrotReader && globalThis.parrotReader.fingerPress)")

private fun jsKeepSentenceRepeatOnPage(x: Double, y: Double, windowMs: Int) {
    js("globalThis.parrotReader.keepSentenceRepeatOnPage(x, y, windowMs)")
}

/**
 * The web's [BridgeBookController]: Readium TS in reader-glue.mjs, which keeps the place across a
 * reflow and scrolls a screen itself, and marks read aloud's words (showSentence).
 */
@Scope(ReaderScope::class)
@Scoped(binds = [BookController::class])
class IosBookController(
    bridge: EpubReaderBridge,
) : BridgeBookController(bridge) {

    private val web get() = bridge as? WebEpubReaderBridge

    /** The words read-aloud is speaking, set by the web read-aloud controller before each mark. */
    var spokenText: String? = null

    override val keepsPlaceOnReflow: Boolean get() = false
    override val stepsScrollPages: Boolean get() = false
    override val blankEndPages: Int get() = 0
    override val toolbarInWindow: Boolean get() = true

    // "Read from here" in the selection panel: a right-click shows it for the word under the mouse.
    override val canReadFromSelection: Boolean get() = true

    override fun lastPressByFinger(): Boolean = jsLastPressByFinger()

    override fun pointerTap(tap: NativeReaderTap): NativeReaderTap =
        if (lastPressByFinger()) tap
        else tap.copy(mouse = true, xFraction = if (jsRightToLeft()) 1 - tap.xFraction else tap.xFraction)

    override fun keepSentenceRepeatOnPage(tap: NativeReaderTap, windowMs: Int) =
        jsKeepSentenceRepeatOnPage(tap.xFraction, tap.yFraction, windowMs)

    override fun firstVisibleSelector(): String? = web?.firstVisibleSelector()

    // Pages side by side as asked, or by the window's width (reader-glue.mjs).
    override fun pagesPerScreen(asked: Int?): Int? = asked

    override suspend fun readingOrderHrefs(): List<String> = bridge.searchReadingOrder()
    override suspend fun positionCount(): Int? = jsPositionCount().takeIf { it > 0 }
    override suspend fun goToTotalProgression(progression: Double): Boolean =
        web?.goToTotalProgression(progression.coerceIn(0.0, 1.0)) ?: false

    override suspend fun showHighlight(locator: LocatorState, fragmentId: String?, follow: Boolean): Boolean {
        val web = web
        val spoken = spokenText
        if (web != null && fragmentId != null && spoken == null) {
            // Narration: marked like read-aloud, and only once the page shows the sentence is
            // it measured for a page turn (Android's nav.go then the decoration).
            if (!web.showNarration(locator.href, locator.type, fragmentId)) return false
        } else if (web == null || fragmentId == null || spoken == null) {
            bridge.applyAudioHighlight(locator.toAudioLocator())
        } else if (!web.showSentence(locator.href, locator.type, fragmentId, spoken, follow, chunkRange(locator, fragmentId))) {
            // The page was built again since the chapter was cut into sentences (Display was
            // open). Cutting it again gives the same ids; the rebuilt page says nothing of where the
            // sentence is, so it is followed.
            runPageScript(ChapterSentenceExtractor.getScript())
            if (!web.showSentence(locator.href, locator.type, fragmentId, spoken, follow = true, chunkRange(locator, fragmentId))) return false
        }
        return true
    }

    override suspend fun markHighlight(locator: LocatorState, goToSentence: Boolean) {
        val web = web ?: return
        val id = locator.fragments?.firstOrNull() ?: return
        val spoken = spokenText ?: return
        if (goToSentence) {
            showHighlight(locator, id, follow = true)
        } else {
            web.showSentence(locator.href, locator.type, id, spoken, follow = false, part = chunkRange(locator, id))
        }
    }

    /** For a sentence read in parts, where the part read now lies in the element's text; null lights it whole (RA-59). */
    private fun chunkRange(locator: LocatorState, id: String): IntRange? {
        val chunk = locator.readAloudChunk ?: return null
        var text: String? = null
        bridge.evaluateJavaScript(elementTextScript(id)) { result -> text = parseElementText(result) } // answers at once on web
        return chunk.rangeIn(text ?: return null)
    }
}
