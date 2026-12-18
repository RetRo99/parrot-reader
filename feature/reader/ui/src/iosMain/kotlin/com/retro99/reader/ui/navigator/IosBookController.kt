package com.retro99.reader.ui.navigator

import com.retro99.epub.api.EpubSpineReader
import com.retro99.reader.ui.bridge.AudioLocator
import com.retro99.reader.ui.bridge.EpubReaderBridge
import com.retro99.reader.ui.bridge.PositionLocator
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.publication.EpubPublication
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** The iPhone's [BridgeBookController]: Readium Swift, its PDF navigator and the EPUB on disk. */
@Scope(ReaderScope::class)
@Scoped(binds = [BookController::class])
class IosBookController(
    bridge: EpubReaderBridge,
    @Provided publication: EpubPublication,
    spineReader: EpubSpineReader,
) : BridgeBookController(bridge) {

    /** The spine, read from the EPUB file: the Swift bridge does not expose Readium's. */
    private val chapterText = publication.filePath?.let { path -> EpubFileChapterText(path, spineReader) }

    override suspend fun readingOrderHrefs(): List<String> = chapterText?.load().orEmpty()

    // A stored href this book does not have (an Audiobookshelf CFI) goes by the share of the book.
    override fun goToPlace(href: String, type: String, progression: Double?, position: Int?, totalProgression: Double?, cssSelector: String?) {
        when (val target = openTarget(href, totalProgression, bridge.searchReadingOrder())) {
            ReaderOpenTarget.Locator -> super.goToPlace(href, type, progression, position, totalProgression, cssSelector)
            is ReaderOpenTarget.TotalProgression -> bridge.goToPosition("", "", null, null, target.progression)
            ReaderOpenTarget.Start -> Unit
        }
    }

    // An empty href asks the Swift bridge for the share of the book.
    override suspend fun goToTotalProgression(progression: Double): Boolean {
        forgetPlace()
        if (goToPdfPage(null, progression.coerceIn(0.0, 1.0))) return true
        bridge.goToPosition(
            href = "",
            type = "",
            progression = null,
            position = null,
            totalProgression = progression.coerceIn(0.0, 1.0),
        )
        return true
    }

    override fun pdfLocator(locator: PositionLocator): LocatorState? =
        bridge.pdfPageCount().takeIf { it > 0 }?.let { count -> IosPdfPositions.saved(locator, count, bridge.getTableOfContents()) }

    override fun goToPdfPage(position: Int?, totalProgression: Double?): Boolean {
        val count = bridge.pdfPageCount().takeIf { it > 0 } ?: return false
        val page = PdfPosition.page(position, totalProgression, count)
        bridge.goToPosition(PdfPosition.HREF, PdfPosition.TYPE, null, page, null)
        return true
    }

    override suspend fun selectionRect(text: PageText): PageRect? {
        val lineHeight = runPageScript(SELECTION_LINE_HEIGHT_SCRIPT)?.trim()?.toDoubleOrNull() ?: 0.0
        return text.rect?.withNeighbourLines(lineHeight)
    }

    override fun isVisibleFixedResource(href: String): Boolean = isFixedSpreadResource(bridge.visibleResourceCount(), hasFacingRecordedResource(href))

    override suspend fun showHighlight(locator: LocatorState, fragmentId: String?, follow: Boolean): Boolean {
        // Read aloud's move is the reader's own: the page it lands on is the place. A sentence
        // already on the page moves nothing (Swift's apply goes to the sentence's start, which can be
        // the page before: a paused narration's seek to the page's first sentence then undid every turn),
        // and releasing then would undo a held reflow. Only in the chapter shown: the same id in the
        // chapter on screen is not the narrated sentence.
        if (fragmentId != null &&
            (isVisibleFixedResource(locator.href) || showsChapterOf(locator.href) && checkSentenceVisibility(fragmentId).showsOnPage)
        ) {
            bridge.markAudioHighlight(audioLocatorOf(locator))
        } else {
            releasePlace()
            bridge.applyAudioHighlight(audioLocatorOf(locator))
        }
        return true
    }

    override suspend fun showRecordedHighlight(locator: LocatorState, fragmentId: String?): Boolean {
        if (fragmentId != null && showsChapterOf(locator.href) && checkSentenceVisibility(fragmentId).showsOnPage) {
            bridge.markAudioHighlight(audioLocatorOf(locator))
        } else {
            moveToRecordedSentence(locator, allowPaused = false)
        }
        return true
    }

    override suspend fun returnToRecordedSentence(locator: LocatorState, durationMs: Long) =
        moveToRecordedSentence(locator, allowPaused = true)

    private suspend fun moveToRecordedSentence(locator: LocatorState, allowPaused: Boolean) {
        releasePlace()
        val target = audioLocatorOf(locator)
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { bridge.cancelRecordedReturnHighlight() }
            if (continuation.isActive) {
                bridge.returnToRecordedHighlight(target, allowPaused) {
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
        }
    }

    override suspend fun markHighlight(locator: LocatorState, goToSentence: Boolean) {
        // A reopen's landing goes to the sentence, by its id, with no turn of its own (round 3).
        val audioLocator = audioLocatorOf(locator)
        if (goToSentence) {
            releasePlace()
            bridge.goToAudioHighlight(audioLocator)
        } else {
            bridge.markAudioHighlight(audioLocator)
        }
    }

    /**
     * The highlight's place: for a sentence read in parts, the part read now, quoted from the
     * page with its text around it so Readium finds that one; the whole element when the page
     * has no such part (RA-59, as RA-23 on Android).
     */
    private suspend fun audioLocatorOf(locator: LocatorState): AudioLocator {
        val whole = locator.toAudioLocator()
        val chunk = locator.readAloudChunk ?: return whole
        val id = whole.fragment ?: return whole
        val text = parseElementText(runPageScript(elementTextScript(id))) ?: return whole
        val range = chunk.rangeIn(text) ?: return whole
        return whole.copy(
            textHighlight = text.substring(range.first, range.last + 1),
            textBefore = text.substring((range.first - QUOTE_CONTEXT_CHARS).coerceAtLeast(0), range.first),
            textAfter = text.substring(range.last + 1, (range.last + 1 + QUOTE_CONTEXT_CHARS).coerceAtMost(text.length)),
        )
    }

    private companion object {
        /** Page text quoted on each side of a part, for Readium to tell repeated words apart. */
        const val QUOTE_CONTEXT_CHARS = 32
    }
}

/**
 * The selection rect grown by one line above and below. The shared toolbar placement keeps
 * Android's gaps, which on iPhone (lollipop handles above and below the text) leave the popup
 * on the next line; placed against this rect it leaves the neighbouring lines free to drag into.
 */
internal fun PageRect.withNeighbourLines(lineHeight: Double): PageRect =
    if (lineHeight > 0.0) copy(top = top - lineHeight, bottom = bottom + lineHeight) else this

/** The CSS line height at the selection's end, in the page's CSS px; 0 when there is no selection. */
private const val SELECTION_LINE_HEIGHT_SCRIPT = """(function(){var s=getSelection();if(!s||!s.rangeCount)return 0;
var n=s.focusNode;var e=n&&(n.nodeType===1?n:n.parentElement);if(!e)return 0;var c=getComputedStyle(e);
var h=parseFloat(c.lineHeight);return isNaN(h)?parseFloat(c.fontSize)*1.2:h;})()"""
