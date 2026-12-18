package com.retro99.reader.ui.navigator

import co.touchlab.kermit.Logger
import com.github.michaelbull.result.get
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.epub.api.EpubSpineReader
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.publication.foundContentsFor
import com.retro99.reader.ui.reader.normaliseTocHref
import com.retro99.reader.ui.tts.chapterTitlesByHref

/**
 * [ChapterTextSource] straight from the EPUB file on disk, through the shared zip reader
 * (`lib/epub`): no reader on screen and no Readium. iPhone uses it, because its Readium is
 * Swift (plan section 3.3).
 *
 * [chapterHrefs] is not suspending, so the spine is read once by [load] and kept.
 */
class EpubFileChapterText(
    private val filePath: String,
    private val reader: EpubSpineReader,
) : ChapterTextSource {

    private var hrefs: List<String>? = null

    /** Reads the spine once; an empty list when the file cannot be read. */
    suspend fun load(): List<String> = hrefs ?: (
        reader.readReadingOrderHrefs(filePath).get().orEmpty()
            .map(::normaliseTocHref)
            .distinct()
            .also { loaded -> hrefs = loaded }
        )

    /**
     * Each chapter file's name from the book's Contents (see [chapterTitlesByHref]); empty when it has none.
     * A book whose own list is useless is named by the chapters Parrot finds, as its Contents sheet is.
     */
    suspend fun chapterTitles(
        range: (first: String, last: String) -> String,
        more: (first: String, count: Int) -> String,
        finder: EpubContentsFinder? = null,
        section: suspend (Int) -> String = { "Section $it" },
    ): Map<String, String> {
        val own = reader.readTableOfContents(filePath).get().orEmpty().map { entry -> TocItemUiModel(entry.href, entry.title) }
        val order = reader.readReadingOrderHrefs(filePath).get().orEmpty()
        val contents = foundContentsFor(own, filePath, order, finder, section) ?: own
        return chapterTitlesByHref(contents.map { item -> item.href to item.title }, range, more)
    }

    override fun chapterHrefs(): List<String> = hrefs.orEmpty()

    override suspend fun chapterSource(chapterHref: String): String? =
        reader.readChapterSource(filePath, normaliseTocHref(chapterHref)).get()

    /** Empty when the chapter cannot be read: callers treat it as "nothing to read", not a failure. */
    override suspend fun sentenceTexts(chapterHref: String): List<String> {
        val xhtml = chapterSource(chapterHref) ?: return emptyList()
        return runCatching { headlessChapterSentenceTexts(xhtml) }
            .onFailure { error -> Logger.e(error, tag = "EpubFileChapterText") { "Could not split a chapter" } }
            .getOrDefault(emptyList())
    }
}
