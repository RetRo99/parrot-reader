package com.retro99.reader.ui.navigator

import com.retro99.base.text.percentDecode
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.server.api.TextAnchor
import com.retro99.reader.ui.tts.TtsSentenceChunker
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * The reader's sentence splitter, in JavaScript: `splitSentences(text)` and its helpers. The one
 * rule for where a sentence ends; [ChapterSentenceExtractor]'s script and [SavedPageScript]'s
 * bookmark quotes both include it, and `splitSentences` in ChapterSentenceSplitter.kt is its
 * Kotlin port, held to it by `ChapterSentenceSplitterTest` (`tools/parity/js_sentence_oracle.py`).
 */
internal const val SENTENCE_SPLITTER_JS = """
            function splitSentences(text) {
                const result = [];
                let start = 0;
                let i = 0;
                // Every branch below must move i forward. If one ever stops moving it,
                // say so and stop: a splitter that spins takes the renderer process with
                // it, so the reader loses not just this chapter but every page opened
                // afterwards, in silence. That is what 2e4d0b59 did for a month. Failing
                // here turns the next such mistake into one reported chapter.
                let previous = -1;
                while (i < text.length) {
                    if (i === previous) {
                        throw new Error('splitSentences made no progress at index ' + i);
                    }
                    previous = i;
                    const ch = text[i];
                    const fullWidth = isFullWidthTerminator(ch);
                    if (ch === '.' || ch === '!' || ch === '?' || ch === '\u2026' || fullWidth) {
                        if (ch === '.' && isEllipsis(text, i)) {
                            const ellipsisEnd = findEllipsisEnd(text, i);
                            // Judge the whole run once, at its last stop. This jumps *to*
                            // that stop and not to the one before it: `ellipsisEnd - 1`
                            // equals i on the second-to-last stop of the run, and with no
                            // i++ on this path i then stopped moving for ever.
                            if (i < ellipsisEnd) { i = ellipsisEnd; continue; }
                            if (!endsSentenceAfterEllipsis(text, ellipsisEnd)) { i++; continue; }
                        }
                        // The one-character ellipsis follows the same rule as three dots.
                        if (ch === '\u2026' && !endsSentenceAfterEllipsis(text, i)) { i++; continue; }
                        if (ch === '.' && isDecimal(text, i)) { i++; continue; }
                        if (ch === '.' && isAbbreviation(text, i)) { i++; continue; }
                        if (ch === '.' && isOrdinalDot(text, i)) { i++; continue; }

                        let end = i + 1;
                        while (end < text.length && isClosingQuote(text[end])) end++;

                        const next = text[end];
                        if (
                            fullWidth ||
                            next === undefined || next === ' ' ||
                            next === '\n' || next === '\t'
                        ) {
                            if (text.slice(start, end).trim().length > 0) {
                                result.push({ start: start, end: end });
                            }
                            start = end;
                            while (
                                start < text.length &&
                                (
                                    text[start] === ' ' ||
                                    text[start] === '\n' ||
                                    text[start] === '\t'
                                )
                            ) {
                                start++;
                            }
                            i = start;
                            continue;
                        }
                    }
                    i++;
                }
                if (start < text.length && text.slice(start).trim().length > 0) {
                    result.push({ start: start, end: text.length });
                }
                return result;
            }

            function isDecimal(text, index) {
                if (index <= 0 || index + 1 >= text.length) return false;
                return isDigit(text[index - 1]) && isDigit(text[index + 1]);
            }

            // "3. decembra", "am 3. Dezember", "3. 12. 1800": a dot after a one to three digit
            // number that a lower-case word, a German month or the rest of a date follows is an
            // ordinal, not a sentence end. "in 1999. The next" and "Platz 3. Dann" still end.
            // April, August, September and November are English words too, so they need date
            // evidence: a digit after them or a German date word before the number.
            function isOrdinalDot(text, index) {
                let digits = 0;
                while (digits < 4 && index - 1 - digits >= 0 && isDigit(text[index - 1 - digits])) digits++;
                if (digits < 1 || digits > 3) return false;
                let next = index + 1;
                if (!isOrdinalGap(text[next])) return false;
                while (isOrdinalGap(text[next])) next++;
                const c = text[next];
                if (c === undefined) return false;
                if (/\p{Ll}/u.test(c)) return true;
                if (isDigit(c)) {
                    // The last part of "3. 12. 1800": the number before this one was an ordinal too.
                    if (/\d{1,2}\.[ \n\t\r ]+$/.test(text.slice(Math.max(0, index - digits - 12), index - digits))) return true;
                    // The first part of "3. 12. 1800", but not "Platz 3. 4. Platz".
                    if (/^\d{1,2}\.[ \n\t\r ]+\d/.test(text.slice(next, next + 40))) return true;
                }
                const word = (/^\p{L}+/u.exec(text.slice(next, next + 12)) || [''])[0].toLowerCase();
                if (['januar', 'jänner', 'jaenner', 'februar', 'märz', 'maerz', 'mai', 'juni', 'juli', 'oktober', 'dezember'].indexOf(word) >= 0) return true;
                if (['april', 'august', 'september', 'november'].indexOf(word) < 0) return false;
                return /^[ \n\t\r ]+\d/.test(text.slice(next + word.length, next + word.length + 6)) ||
                    /(^|[^\p{L}])(am|vom|bis|zum|den|dem|seit|ab)[ \n\t\r ]+$/iu.test(text.slice(Math.max(0, index - digits - 14), index - digits));
            }

            function isOrdinalGap(c) {
                return c === ' ' || c === '\n' || c === '\t' || c === '\r' || c === '\u00a0';
            }

            function isAbbreviation(text, index) {
                let begin = index - 1;
                while (
                    begin >= 0 &&
                    !/\s/.test(text[begin]) &&
                    '([{,"\''.indexOf(text[begin]) < 0
                ) {
                    begin--;
                }
                const rawToken = text.slice(begin + 1, index);
                if (rawToken.length === 0) return false;
                const token = rawToken.toLowerCase();
                const abbreviations = [
                    'mr','mrs','ms','dr','prof','sr','jr','st','vs','etc','no','vol','ch','pp',
                    'fig','inc','ltd','co','corp','dept','univ','approx','est','al','e.g','i.e',
                    'a.m','p.m','u.s','u.k'
                ];
                if (abbreviations.indexOf(token) >= 0) return true;
                if (rawToken.length <= 2 && /^[A-Z]+$/.test(rawToken)) return true;
                return false;
            }

            function isEllipsis(text, index) {
                return findEllipsisEnd(text, index) >= 0;
            }

            function findEllipsisEnd(text, index) {
                let start = index;
                while (start > 0 && text[start - 1] === '.') start--;
                let end = index;
                while (end + 1 < text.length && text[end + 1] === '.') end++;
                return end - start >= 2 ? end : -1;
            }

            function endsSentenceAfterEllipsis(text, index) {
                let next = index + 1;
                while (
                    next < text.length &&
                    (
                        text[next] === ' ' || text[next] === '\n' || text[next] === '\t' ||
                        text[next] === '"' || text[next] === "'" || text[next] === '\u201c' ||
                        text[next] === '\u201d' || text[next] === '\u2018' || text[next] === '\u2019'
                    )
                ) {
                    next++;
                }
                if (next >= text.length) return true;
                return text[next] === text[next].toUpperCase() && text[next] !== text[next].toLowerCase();
            }

            function isDigit(c) {
                return c >= '0' && c <= '9';
            }

            // Japanese and Chinese sentence endings. No space follows them, so they end a
            // sentence wherever they appear.
            function isFullWidthTerminator(c) {
                return c === '\u3002' || c === '\uFF01' ||
                    c === '\uFF1F' || c === '\u22EF';
            }

            function isClosingQuote(c) {
                return c === '"' || c === '\u201d' || c === '\'' || c === '\u2019' ||
                    c === '\u300D' || c === '\u300F' || c === '\uFF09' ||
                    c === '\u3015' || c === '\u3011';
            }
"""

object ChapterSentenceExtractor : KoinComponent {

    private val analytics: Analytics by inject<Analytics>()

    private val jsonParser = Json { ignoreUnknownKeys = true }

    private const val READABLE_CONTENT_CHECK_JS = """
        (function() {
            const body = document.body;
            if (!body) return false;
            const text = (body.innerText || body.textContent || '')
                .replace(/\s+/g, ' ')
                .trim();
            return text.length > 0;
        })()
    """

    private const val SENTENCE_EXTRACTION_JS = """
        (function() {
            const sentenceSelector = '.parrot-sentence, [id*=".xhtml-sentence"]';
            try {
                if (!hasSentenceElements()) {
                    buildSentenceSpans();
                }
                return JSON.stringify({ status: 'success', sentences: collect() });
            } catch (e) {
                return JSON.stringify({ status: 'error', message: String(e) });
            }

            function hasSentenceElements() {
                return document.querySelectorAll(sentenceSelector).length > 0;
            }

            function collect() {
                const nodes = document.querySelectorAll(sentenceSelector);
                // Same chapter coordinate system as VisibleTextRangeDetector,
                // including whitespace nodes and excluding script/style/noscript.
                const spans = new Map();
                const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, {
                    acceptNode: function(node) {
                        const tag = node.parentElement && node.parentElement.tagName;
                        return !tag || tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT'
                            ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT;
                    }
                });
                let offset = 0;
                let node;
                while ((node = walker.nextNode())) {
                    const el = node.parentElement.closest(sentenceSelector);
                    if (el) {
                        let span = spans.get(el);
                        if (!span) { span = { start: offset, raw: '' }; spans.set(el, span); }
                        span.raw += node.nodeValue || '';
                    }
                    offset += (node.nodeValue || '').length;
                }
                const result = [];
                for (let i = 0; i < nodes.length; i++) {
                    const el = nodes[i];
                    const id = el.id;
                    if (!id) continue;
                    if (el.querySelector(sentenceSelector)) continue;
                    const text = (el.textContent || '').replace(/\s+/g, ' ').trim();
                    if (text.length === 0) continue;
                    const span = spans.get(el);
                    result.push({ id: id, t: encodeURIComponent(text),
                        start: span ? span.start : null, r: span ? encodeURIComponent(span.raw) : null });
                }
                return result;
            }

            function buildSentenceSpans() {
                const body = document.body;
                if (!body) return;

                const walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT, {
                    acceptNode: function(node) {
                        if (!node.nodeValue || node.nodeValue.trim().length === 0) {
                            return NodeFilter.FILTER_REJECT;
                        }
                        const parent = node.parentElement;
                        if (!parent) return NodeFilter.FILTER_REJECT;
                        const tag = parent.tagName;
                        if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT') {
                            return NodeFilter.FILTER_REJECT;
                        }
                        if (parent.closest(sentenceSelector)) {
                            return NodeFilter.FILTER_REJECT;
                        }
                        return NodeFilter.FILTER_ACCEPT;
                    }
                });

                const groups = [];
                let currentGroup = null;
                let current;
                while ((current = walker.nextNode())) {
                    const block = findTextBlock(current.parentElement, body);
                    if (!currentGroup || currentGroup.block !== block) {
                        currentGroup = { block: block, nodes: [] };
                        groups.push(currentGroup);
                    }
                    currentGroup.nodes.push(current);
                }

                const plans = [];
                let counter = 0;
                for (let i = 0; i < groups.length; i++) {
                    const group = groups[i];
                    const text = group.nodes.map(function(node) {
                        return node.nodeValue || '';
                    }).join('');
                    const sentences = splitSentences(text);
                    const segments = [];
                    for (let j = 0; j < sentences.length; j++) {
                        const sentence = sentences[j];
                        if (text.slice(sentence.start, sentence.end).trim().length === 0) continue;
                        segments.push({
                            start: sentence.start,
                            end: sentence.end,
                            id: 'parrot-sentence-' + (counter++)
                        });
                    }
                    if (segments.length > 0) {
                        plans.push({ nodes: group.nodes, segments: segments });
                    }
                }

                for (let i = plans.length - 1; i >= 0; i--) {
                    wrapGroupSentences(plans[i]);
                }
            }

            function findTextBlock(element, body) {
                if (!element) return body;
                const blockSelector =
                    'p,h1,h2,h3,h4,h5,h6,li,blockquote,figcaption,' +
                    'td,th,dt,dd,div,section,article';
                return element.closest(blockSelector) || body;
            }

            function wrapGroupSentences(plan) {
                for (let i = plan.segments.length - 1; i >= 0; i--) {
                    const segment = plan.segments[i];
                    const start = locateBoundary(plan.nodes, segment.start, false);
                    const end = locateBoundary(plan.nodes, segment.end, true);
                    if (!start || !end) continue;

                    const range = document.createRange();
                    range.setStart(start.node, start.offset);
                    range.setEnd(end.node, end.offset);
                    if (range.collapsed) continue;

                    const contents = range.extractContents();
                    const span = document.createElement('span');
                    span.className = 'parrot-sentence';
                    span.id = segment.id;
                    span.appendChild(contents);
                    range.insertNode(span);
                }
            }

            function locateBoundary(nodes, targetOffset, isEnd) {
                let consumed = 0;
                for (let i = 0; i < nodes.length; i++) {
                    const node = nodes[i];
                    const length = node.nodeValue ? node.nodeValue.length : 0;
                    const nodeEnd = consumed + length;
                    if (
                        targetOffset < nodeEnd ||
                        (isEnd && targetOffset === nodeEnd) ||
                        i === nodes.length - 1
                    ) {
                        return {
                            node: node,
                            offset: Math.min(Math.max(targetOffset - consumed, 0), length)
                        };
                    }
                    consumed = nodeEnd;
                }
                return null;
            }

            ${SENTENCE_SPLITTER_JS}
        })()
    """

    /**
     * Returns the text before and after the start of the visible page, as
     * `{status, before, after}` with both texts URI-encoded. Used for the position's text anchor.
     */
    private const val TEXT_ANCHOR_JS = """
        (function() {
            try {
                window.parrotVisibleTextPoint = null;
                const body = document.body;
                if (!body) return JSON.stringify({ status: 'error', message: 'no body' });
                const nodes = [];
                const walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT, {
                    acceptNode: function(node) {
                        if (!node.nodeValue || node.nodeValue.trim().length === 0) {
                            return NodeFilter.FILTER_REJECT;
                        }
                        const parent = node.parentElement;
                        if (!parent) return NodeFilter.FILTER_REJECT;
                        const tag = parent.tagName;
                        if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT') {
                            return NodeFilter.FILTER_REJECT;
                        }
                        return NodeFilter.FILTER_ACCEPT;
                    }
                });
                let current;
                while ((current = walker.nextNode())) nodes.push(current);

                const width = window.innerWidth;
                const height = window.innerHeight;
                function isVisible(node, start, end) {
                    const range = document.createRange();
                    range.setStart(node, start);
                    range.setEnd(node, end);
                    const rects = range.getClientRects();
                    for (let i = 0; i < rects.length; i++) {
                        const rect = rects[i];
                        if (rect.width === 0 && rect.height === 0) continue;
                        if (rect.right > 0 && rect.left < width &&
                            rect.bottom > 0 && rect.top < height) {
                            return true;
                        }
                    }
                    return false;
                }
                function endsBefore(node, offset) {
                    const range = document.createRange();
                    range.setStart(node, offset);
                    range.setEnd(node, offset + 1);
                    const rect = range.getBoundingClientRect();
                    return rect.right <= 0 || rect.bottom <= 0;
                }
                // A cut index moved back off the middle of an emoji (a surrogate pair):
                // encodeURIComponent throws "URI malformed" on half of one.
                function whole(text, index) {
                    const code = text.charCodeAt(index - 1);
                    return code >= 0xD800 && code <= 0xDBFF ? index - 1 : index;
                }

                let index = -1;
                let offset = 0;
                for (let i = 0; i < nodes.length; i++) {
                    const length = nodes[i].nodeValue.length;
                    if (!isVisible(nodes[i], 0, length)) continue;
                    index = i;
                    let low = 0;
                    let high = length - 1;
                    while (low < high) {
                        const middle = Math.floor((low + high) / 2);
                        if (endsBefore(nodes[i], middle)) low = middle + 1; else high = middle;
                    }
                    offset = whole(nodes[i].nodeValue, low);
                    break;
                }
                if (index < 0) {
                    return JSON.stringify({ status: 'error', message: 'nothing visible' });
                }
                window.parrotVisibleTextPoint = { node: nodes[index], offset: offset };

                let before = nodes[index].nodeValue.slice(0, offset);
                for (let i = index - 1; i >= 0 && before.length < 400; i--) {
                    before = nodes[i].nodeValue + ' ' + before;
                }
                let after = nodes[index].nodeValue.slice(offset);
                for (let i = index + 1; i < nodes.length && after.length < 600; i++) {
                    after = after + ' ' + nodes[i].nodeValue;
                }
                return JSON.stringify({
                    status: 'success',
                    before: encodeURIComponent(before.slice(whole(before, Math.max(0, before.length - 400)))),
                    after: encodeURIComponent(after.slice(0, whole(after, 600)))
                });
            } catch (e) {
                return JSON.stringify({ status: 'error', message: String(e) });
            }
        })()
    """

    fun getScript(): String = SENTENCE_EXTRACTION_JS.trimIndent()

    fun getTextAnchorScript(): String = TEXT_ANCHOR_JS.trimIndent()

    /** The anchor from [getTextAnchorScript]'s result, trimmed to 20 words before, 30 after. */
    fun parseTextAnchor(json: String): TextAnchor? {
        return try {
            val data = jsonParser.decodeFromString<TextAnchorResult>(json)
            if (data.status != "success") return null
            TextAnchor.of(
                before = percentDecode(data.before),
                after = percentDecode(data.after),
            )
        } catch (e: Exception) {
            analytics.logException(e, DiagnosticContext(screen = "reader", operation = "parse_text_anchor", outcome = "failed"))
            null
        }
    }

    fun getReadableContentCheckScript(): String = READABLE_CONTENT_CHECK_JS.trimIndent()

    fun parseResult(json: String): List<TtsSentence> = parseResultOrNull(json).orEmpty()

    /** [parseResult], with null for a script that failed or a result that does not parse: not "no sentences". */
    fun parseResultOrNull(json: String): List<TtsSentence>? {
        return try {
            val data = jsonParser.decodeFromString<ChapterSentencesResult>(json)
            if (data.status != "success") {
                // Not silence: the script's own message says which chapter it was and,
                // for the stall guard, at which character the splitter stopped moving.
                analytics.logException(
                    IllegalStateException(data.message ?: "no message"),
                    DiagnosticContext(screen = "reader", operation = "chapter_sentence_script", outcome = "failed"),
                )
                return null
            }
            data.sentences
                .flatMap { item ->
                    val raw = item.rawText?.let(::percentDecode)
                    val mapping = raw?.let(::normalizedOffsets)
                    val normalized = raw?.replace(Regex("\\s+"), " ")?.trim()
                    var cursor = 0
                    TtsSentenceChunker.chunk(percentDecode(item.text)).map { text ->
                        val from = normalized?.indexOf(text, cursor) ?: -1
                        val start = if (from >= 0) mapping?.getOrNull(from) else null
                        val end = if (from >= 0) mapping?.getOrNull(from + text.length - 1)?.plus(1) else null
                        if (from >= 0) cursor = from + text.length
                        ParsedSentence(
                            elementId = item.id,
                            text = text,
                            startOffset = if (start != null) item.startOffset?.plus(start) else null,
                            rawText = if (start != null && end != null) raw?.substring(start, end) else null,
                        )
                    }
                }
                .mapIndexed { index, sentence ->
                    TtsSentence(
                        index = index,
                        elementId = sentence.elementId,
                        text = sentence.text,
                        startOffset = sentence.startOffset,
                        rawText = sentence.rawText,
                    )
                }
        } catch (e: Exception) {
            analytics.logException(e, DiagnosticContext(screen = "reader", operation = "parse_chapter_sentences", outcome = "failed"))
            null
        }
    }

    /** Maps normalized chunk characters back to unchanged chapter coordinates. */
    private fun normalizedOffsets(raw: String): List<Int> {
        val offsets = mutableListOf<Int>()
        var whitespace: Int? = null
        raw.forEachIndexed { index, char ->
            if (char.isWhitespace()) {
                if (offsets.isNotEmpty() && whitespace == null) whitespace = index
            } else {
                whitespace?.let { offsets += it }
                whitespace = null
                offsets += index
            }
        }
        return offsets
    }
}

@Serializable
internal data class ChapterSentencesResult(
    @SerialName("status")
    val status: String,
    @SerialName("sentences")
    val sentences: List<ChapterSentenceJson> = emptyList(),
    /** What the script's own catch, including the splitter's stall guard, said went wrong. */
    @SerialName("message")
    val message: String? = null,
)

@Serializable
internal data class ChapterSentenceJson(
    @SerialName("id")
    val id: String? = null,
    @SerialName("t")
    val text: String = "",
    @SerialName("start") val startOffset: Int? = null,
    @SerialName("r") val rawText: String? = null,
)

@Serializable
internal data class TextAnchorResult(
    @SerialName("status")
    val status: String,
    @SerialName("before")
    val before: String = "",
    @SerialName("after")
    val after: String = "",
)

private data class ParsedSentence(
    val elementId: String?,
    val text: String,
    val startOffset: Int? = null,
    val rawText: String? = null,
)
