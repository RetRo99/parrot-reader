package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.server.api.TextAnchor

/**
 * What every page change reads from the page by script, one copy for Android's WebView and the
 * iPhone/web bridge: the chapter's word count (once per chapter), the page within the chapter,
 * and the text anchor saved with the position. [evaluate] runs a page script and returns its
 * JSON result, null when it could not run.
 */
internal class ChapterPlaceReader(
    /** Read on every page: the web's bridge has none, its pages end with the text. */
    private val blankEndPages: () -> Int = { 1 },
    private val evaluate: suspend (String) -> String?,
) {
    private val wordCounts = mutableMapOf<String, Int>()

    /** The page within the chapter at [href]; null [href] leaves the word count out. */
    suspend fun chapterInfo(href: String?): ChapterInfo? {
        val words = href?.let { wordCount(it) }
        val page = evaluate(ChapterPageCalculator.getPageCalculationScript()) ?: return null
        return ChapterPageCalculator.parsePageResult(page, words, blankEndPages())
    }

    /** The text around the start of the visible page. */
    suspend fun textAnchor(): TextAnchor? =
        evaluate(ChapterSentenceExtractor.getTextAnchorScript())?.let(ChapterSentenceExtractor::parseTextAnchor)

    // A chapter's words do not change: counted once.
    private suspend fun wordCount(href: String): Int? {
        wordCounts[href]?.let { return it }
        val result = evaluate(ChapterWordCountCalculator.getWordCountScript()) ?: return null
        return ChapterWordCountCalculator.parseWordCountResult(result)?.also { wordCounts[href] = it }
    }
}
