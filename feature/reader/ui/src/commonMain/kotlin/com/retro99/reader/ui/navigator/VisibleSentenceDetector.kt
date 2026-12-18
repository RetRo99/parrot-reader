package com.retro99.reader.ui.navigator

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.floor
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Utility for detecting the first visible sentence element in the EPUB WebView viewport.
 *
 * This is used to get precise audio positioning when the user manually navigates
 * to a different page/chapter. By finding the first visible sentence, we can
 * start audio playback from the exact position the user is viewing.
 *
 * Sentence elements are identified by having IDs (e.g., "chapter44.xhtml-sentence50").
 */
object VisibleSentenceDetector : KoinComponent {

    private val analytics: Analytics by inject<Analytics>()

    private val jsonParser = Json { ignoreUnknownKeys = true }

    /**
     * JavaScript listing the sentences on the page shown (RA-9).
     *
     * For each sentence it reports the first of its line boxes that overlaps the viewport,
     * so a sentence begun on the page before counts too. When none overlaps (an image page)
     * it names the first sentence after the viewport. It also reports the column width, so
     * a two-page spread can be read left column first. Kotlin picks ([parseResult]).
     */
    private const val VISIBLE_SENTENCE_JS = """
        (function() {
            const vw = window.innerWidth;
            const vh = window.innerHeight;
            const columns = parseInt(getComputedStyle(document.documentElement).columnCount, 10);
            const columnWidth = columns > 1 ? vw / columns : vw;

            // Match only app-generated spans and the media-overlay IDs supported by the reader.
            const sentenceSelector = '.parrot-sentence, [id*=".xhtml-sentence"]';
            const elements = ELEMENTS;

            const candidates = [];
            let nextId = null;
            for (let i = 0; i < elements.length; i++) {
                const el = elements[i];
                if (!el.id) continue;
                const rects = el.getClientRects();
                let shown = null;
                for (let j = 0; j < rects.length; j++) {
                    const r = rects[j];
                    if (r.width > 0 && r.right > 0 && r.left < vw && r.bottom > 0 && r.top < vh) {
                        shown = r;
                        break;
                    }
                }
                if (shown) {
                    candidates.push({ id: el.id, left: shown.left, top: shown.top });
                } else if (USE_NEXT && rects.length > 0 && (rects[0].left >= vw || rects[0].top >= vh)) {
                    // Past the page: nothing later is on it. On an image page this is the start.
                    if (candidates.length === 0) nextId = el.id;
                    break;
                }
            }
            return JSON.stringify({
                status: 'found',
                columnWidth: columnWidth,
                candidates: candidates,
                nextId: nextId
            });
        })()
    """

    /**
     * Gets the JavaScript for finding the first visible sentence element.
     *
     * @return The JavaScript code ready to execute
     */
    fun getScript(fragmentIds: List<String>? = null): String {
        val lookup = if (fragmentIds == null) "document.querySelectorAll(sentenceSelector)"
        else "${JsonArray(fragmentIds.map(::JsonPrimitive))}.map(id => document.getElementById(id)).filter(Boolean)"
        return VISIBLE_SENTENCE_JS.replace("USE_NEXT", (fragmentIds == null).toString()).replace("ELEMENTS", lookup).trimIndent()
    }

    /**
     * Parses the JSON result from the visible sentence detection JavaScript.
     *
     * @param json The raw JSON string from JavaScript evaluation
     * @return The element ID of the first visible sentence, or null if not found
     */
    fun parseResult(json: String, allowNext: Boolean = true): String? {
        return try {
            val data = jsonParser.decodeFromString<VisibleSentenceResult>(json)
            if (data.status == "found") pickVisibleSentence(data) ?: data.nextId.takeIf { allowNext } else null
        } catch (e: Exception) {
            analytics.logException(e, DiagnosticContext(screen = "reader", operation = "parse_visible_sentence", outcome = "failed"))
            null
        }
    }

    /** Left column first, then the top; never the chapter's last sentence. */
    private fun pickVisibleSentence(data: VisibleSentenceResult): String? {
        val columnWidth = data.columnWidth?.takeIf { it > 0 } ?: Double.MAX_VALUE
        return data.candidates
            .minWithOrNull(compareBy<VisibleSentenceCandidate>({ floor(it.left / columnWidth) }, { it.top }))
            ?.id
    }
}

/**
 * Data class for parsing the visible sentence detection JavaScript result.
 */
@Serializable
internal data class VisibleSentenceResult(
    @SerialName("status")
    val status: String,
    @SerialName("columnWidth")
    val columnWidth: Double? = null,
    @SerialName("candidates")
    val candidates: List<VisibleSentenceCandidate> = emptyList(),
    @SerialName("nextId")
    val nextId: String? = null,
)

@Serializable
internal data class VisibleSentenceCandidate(
    val id: String,
    val left: Double,
    val top: Double,
)
