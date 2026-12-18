package com.retro99.server.kosync

import com.github.michaelbull.result.get
import com.retro99.epub.api.EpubXPointerConverter
import com.retro99.epub.api.ParrotToXPointerRung
import com.retro99.epub.api.TextQuote
import com.retro99.epub.api.XPointerRung
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressSnapshot
import kotlin.math.floor
import kotlin.math.round

enum class KosyncFormat { Epub, Pdf }

/** A book on this device, found by its kosync document id. R5 supplies these. */
data class KosyncBook(
    val entityId: String,
    val libraryBookId: String?,
    val format: KosyncFormat,
    /** The original imported file; null when it is not on this device. */
    val filePath: String?,
    /** PDF only: the page count, for `percentage = page / pages`. */
    val pageCount: Int?,
)

fun interface KosyncBookSource {
    suspend fun find(documentId: String): KosyncBook?
}

enum class KosyncUnmappable {
    /** The snapshot has no chapter (EPUB) or page (PDF). */
    NoPlace,

    /** The book's file is not on this device. */
    NoFile,

    /** The chapter is not in the book's spine. */
    NotInBook,

    /** The file could not be read. */
    FileUnreadable,
}

sealed interface KosyncOutgoing {
    /** [rung] says how exactly an EPUB place was written; null for a PDF. */
    data class Ready(val progress: String, val percentage: Double, val rung: ParrotToXPointerRung?) : KosyncOutgoing

    data class Unmappable(val reason: KosyncUnmappable) : KosyncOutgoing
}

/**
 * A pulled place in Parrot's terms. [snapshot] is null when nothing usable came out; it carries no
 * timestamps (the transport adds them) and a `totalProgression` for an EPUB only when [KosyncChapterShares] could work it out.
 * [kosyncPercentage] is KOReader's own layout share and must never be compared with Parrot's.
 */
data class KosyncIncoming(
    val snapshot: ProgressSnapshot?,
    /** How far the pointer was followed; null for a PDF. */
    val rung: XPointerRung?,
    val kosyncPercentage: Double,
    val quote: TextQuote?,
)

/**
 * Parrot position <-> kosync `progress` and `percentage`. EPUB goes through [EpubXPointerConverter]
 * (the book's own file is read), PDF is the page number: 1-based, a string in both directions.
 */
class KosyncProgressMapper(
    private val converter: EpubXPointerConverter,
    /** Fills a pulled EPUB place's share of the book; without it the place has none. */
    private val shares: KosyncChapterShares = KosyncChapterShares.None,
) {

    suspend fun toKosync(book: KosyncBook, snapshot: ProgressSnapshot): KosyncOutgoing = when (book.format) {
        KosyncFormat.Pdf -> pdfOut(book, snapshot)
        KosyncFormat.Epub -> epubOut(book, snapshot)
    }

    suspend fun toParrot(book: KosyncBook, remote: KosyncRemoteProgress): KosyncIncoming = when (book.format) {
        KosyncFormat.Pdf -> pdfIn(book, remote)
        KosyncFormat.Epub -> epubIn(book, remote)
    }

    private fun pdfOut(book: KosyncBook, snapshot: ProgressSnapshot): KosyncOutgoing {
        val position = snapshot.position?.takeIf { it >= 1 } ?: return KosyncOutgoing.Unmappable(KosyncUnmappable.NoPlace)
        // The count: the book's, else the one Parrot's saved place gives back ((page - 1) / count, as PdfPosition.pageCount).
        val pages = book.pageCount?.takeIf { it >= 1 } ?: pagesFromSavedPlace(position, snapshot.totalProgression)
        val page = if (pages != null) position.coerceAtMost(pages) else position
        // Page one with no known count has no share to give; KOReader's is 1 / pages, so 0 is the nearest honest value.
        val percentage = if (pages != null) page.toDouble() / pages else 0.0
        return KosyncOutgoing.Ready(page.toString(), percentage.clamped(), rung = null)
    }

    private suspend fun epubOut(book: KosyncBook, snapshot: ProgressSnapshot): KosyncOutgoing {
        val href = snapshot.locator?.href ?: return KosyncOutgoing.Unmappable(KosyncUnmappable.NoPlace)
        val file = book.filePath ?: return KosyncOutgoing.Unmappable(KosyncUnmappable.NoFile)
        val result = converter.fromParrot(file, href, snapshot.progression, quote = null)
        val pointer = result.get() ?: return KosyncOutgoing.Unmappable(
            if (result.isOk) KosyncUnmappable.NotInBook else KosyncUnmappable.FileUnreadable,
        )
        return KosyncOutgoing.Ready(pointer.xpointer.toString(), (snapshot.totalProgression ?: 0.0).clamped(), pointer.rung)
    }

    private fun pdfIn(book: KosyncBook, remote: KosyncRemoteProgress): KosyncIncoming {
        val text = remote.progress.trim()
        val page = text.toIntOrNull() ?: text.toDoubleOrNull()?.takeIf { it == floor(it) }?.toInt()
        val pages = book.pageCount?.takeIf { it >= 1 }
        if (page == null || page < 1) return KosyncIncoming(null, null, remote.percentage, null)
        val at = if (pages != null) page.coerceAtMost(pages) else page
        return KosyncIncoming(
            // The shape Parrot's PDF reader saves (PdfPosition.locator): constant href and type, 1-based page, (page - 1) / pages.
            snapshot = emptySnapshot().copy(
                locator = ProgressLocator(href = PDF_HREF, type = PDF_TYPE, title = null, target = null, cssSelector = null),
                progression = 0.0,
                position = at,
                totalProgression = pages?.let { (at - 1).toDouble() / it },
            ),
            rung = null,
            kosyncPercentage = remote.percentage,
            quote = null,
        )
    }

    private suspend fun epubIn(book: KosyncBook, remote: KosyncRemoteProgress): KosyncIncoming {
        val file = book.filePath ?: return KosyncIncoming(null, null, remote.percentage, null)
        val found = converter.toParrot(file, remote.progress, remote.percentage).get()
            ?: return KosyncIncoming(null, null, remote.percentage, null)
        val place = found.place ?: return KosyncIncoming(null, found.rung, remote.percentage, null)
        return KosyncIncoming(
            snapshot = emptySnapshot().copy(
                locator = ProgressLocator(href = place.href, type = XHTML, title = null, target = null, cssSelector = null),
                progression = place.progression,
                totalProgression = shares.totalProgression(file, place.href, place.progression),
            ),
            rung = found.rung,
            kosyncPercentage = remote.percentage,
            quote = place.quote,
        )
    }

    private fun emptySnapshot() = ProgressSnapshot(
        timestamp = null,
        createdAt = null,
        updatedAt = null,
        locator = null,
        audioTimestampMs = null,
        chapterIndex = null,
        progression = null,
        totalChapters = null,
        totalDurationMs = null,
        totalProgression = null,
        position = null,
    )

    /** 0..1 and four decimals, as KOReader writes its own. */
    private fun Double.clamped(): Double = round(coerceIn(0.0, 1.0) * 10_000) / 10_000

    /** PdfPosition.pageCount: count = round((page - 1) / totalProgression); null on page 1 or without both values. */
    private fun pagesFromSavedPlace(position: Int, totalProgression: Double?): Int? {
        if (position < 2 || totalProgression == null || totalProgression <= 0.0) return null
        return round((position - 1) / totalProgression).toInt().takeIf { it >= position }
    }

    private companion object {
        const val XHTML = "application/xhtml+xml"
        const val PDF_HREF = "pdf"
        const val PDF_TYPE = "application/pdf"
    }
}
