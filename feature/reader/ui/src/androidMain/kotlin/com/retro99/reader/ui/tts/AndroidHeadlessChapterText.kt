package com.retro99.reader.ui.tts

import android.content.Context
import android.util.Log
import com.retro99.reader.ui.navigator.ChapterTextSource
import com.retro99.translations.R as TranslationsR
import com.retro99.reader.ui.navigator.headlessChapterSentenceTexts
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.reader.normaliseTocHref
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.getOrElse

/**
 * A chapter's sentences without a reader on screen: the bytes straight out of the
 * publication, and the pure [headlessChapterSentenceTexts] over them.
 *
 * This opens no navigator, creates no WebView and moves nobody's reading position. The
 * publication is already open — the same one the reader screen or a headless session holds
 * — and reading one resource out of it is what the SMIL provider already does.
 *
 * A Contents href is normalised first, so two Contents entries that point into the same
 * XHTML file are one chapter and one job, which is also how the prepared store keys them.
 */
internal class AndroidHeadlessChapterText(private val epubPublication: EpubPublication) : ChapterTextSource {

    private val publication = epubPublication.publication

    /** The spine, in reading order, as normalised chapter hrefs with no duplicates. */
    override fun chapterHrefs(): List<String> = publication.readingOrder
        .map { link -> normaliseTocHref(link.href.toString()) }
        .distinct()

    /** Each chapter file's name from Contents; the reading order itself carries none. */
    fun chapterTitles(context: Context): Map<String, String?> =
        chapterTitlesByHref(
            epubPublication.tableOfContents.map { item -> item.href to item.title },
            range = context::preparedChapterRange,
            more = context::preparedChapterRangeMore,
        )

    /**
     * The chapter's sentence texts, or an empty list when the resource cannot be read — a
     * protected one, a missing one, or one with no text at all. The caller treats empty as
     * "nothing to prepare", never as a failure to retry for ever.
     */
    override suspend fun sentenceTexts(chapterHref: String): List<String> = withContext(Dispatchers.IO) {
        val xhtml = readChapter(chapterHref) ?: return@withContext emptyList()
        runCatching { headlessChapterSentenceTexts(xhtml) }
            .onFailure { error -> Log.e(TAG, "Could not extract chapter sentences", error) }
            .getOrDefault(emptyList())
    }

    /**
     * The chapter's XHTML as it is in the book, for anything that has to look at the source
     * before trusting what came out of it (see
     * [com.retro99.reader.ui.navigator.headlessChapterTrust]).
     */
    override suspend fun chapterSource(chapterHref: String): String? =
        withContext(Dispatchers.IO) { readChapter(chapterHref) }

    private suspend fun readChapter(chapterHref: String): String? {
        val href = normaliseTocHref(chapterHref)
        return try {
            val url = Url(href) ?: return null
            val resource = publication.get(url) ?: return null
            // The publication decodes its own container; what comes back is the file's
            // bytes. EPUB XHTML is UTF-8 unless it says otherwise, and Readium has already
            // resolved the declared encoding for the navigator's sake.
            resource.read().getOrElse { return null }.decodeToString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // No href in the message: a chapter path is part of a book's identity.
            Log.e(TAG, "Could not read a chapter resource", error)
            null
        }
    }

    private companion object {
        const val TAG = "HeadlessChapterText"
    }
}

internal fun Context.preparedChapterRange(first: String, last: String): String =
    getString(TranslationsR.string.tts_chapter_name_range, first, last)

internal fun Context.preparedChapterRangeMore(first: String, count: Int): String =
    getString(TranslationsR.string.tts_chapter_name_range_more, first, count.toString())
