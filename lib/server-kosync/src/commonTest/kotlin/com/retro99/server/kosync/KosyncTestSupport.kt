package com.retro99.server.kosync

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubPlace
import com.retro99.epub.api.EpubPointerToParrot
import com.retro99.epub.api.EpubXPointerConverter
import com.retro99.epub.api.ParrotToXPointer
import com.retro99.epub.api.ParrotToXPointerRung
import com.retro99.epub.api.TextQuote
import com.retro99.epub.api.XPointerRung
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressSnapshot

/** A converter that answers what the test gives it and remembers what it was asked. */
internal class FakeConverter(
    var toParrotAnswer: AppResult<EpubPointerToParrot> = Ok(EpubPointerToParrot(null, XPointerRung.None)),
    var fromParrotAnswer: AppResult<ParrotToXPointer?> = Ok(null),
) : EpubXPointerConverter {
    data class ToParrotCall(val filePath: String, val progress: String?, val percentage: Double?)
    data class FromParrotCall(val filePath: String, val href: String, val progression: Double?, val quote: TextQuote?)

    val toParrotCalls = mutableListOf<ToParrotCall>()
    val fromParrotCalls = mutableListOf<FromParrotCall>()

    override suspend fun toParrot(filePath: String, progress: String?, percentage: Double?): AppResult<EpubPointerToParrot> {
        toParrotCalls += ToParrotCall(filePath, progress, percentage)
        return toParrotAnswer
    }

    override suspend fun fromParrot(filePath: String, href: String, progression: Double?, quote: TextQuote?): AppResult<ParrotToXPointer?> {
        fromParrotCalls += FromParrotCall(filePath, href, progression, quote)
        return fromParrotAnswer
    }
}

internal fun xpointerAnswer(text: String, rung: ParrotToXPointerRung = ParrotToXPointerRung.Progression): AppResult<ParrotToXPointer?> =
    Ok(ParrotToXPointer(requireNotNull(com.retro99.epub.api.parseKoXPointer(text)) { text }, rung))

internal fun placeAnswer(href: String, progression: Double, rung: XPointerRung, quote: TextQuote? = null): AppResult<EpubPointerToParrot> =
    Ok(EpubPointerToParrot(EpubPlace(href, progression, quote), rung))

internal fun failedAnswer(): AppResult<Nothing> = Err(AppError.UnknownError(RuntimeException("boom")))

internal fun epubSnapshot(
    href: String? = "OEBPS/ch2.xhtml",
    progression: Double? = 0.25,
    totalProgression: Double? = 0.4,
): ProgressSnapshot = ProgressSnapshot(
    timestamp = 1_000L,
    createdAt = null,
    updatedAt = null,
    locator = href?.let { ProgressLocator(it, "application/xhtml+xml", null, null, null) },
    audioTimestampMs = null,
    chapterIndex = null,
    progression = progression,
    totalChapters = null,
    totalDurationMs = null,
    totalProgression = totalProgression,
    position = null,
)

internal fun pdfSnapshot(page: Int?, totalProgression: Double? = null): ProgressSnapshot = ProgressSnapshot(
    timestamp = 1_000L,
    createdAt = null,
    updatedAt = null,
    locator = null,
    audioTimestampMs = null,
    chapterIndex = null,
    progression = null,
    totalChapters = null,
    totalDurationMs = null,
    totalProgression = totalProgression,
    position = page,
)

internal val EPUB_BOOK = KosyncBook(entityId = "book-1", libraryBookId = "lib-1", format = KosyncFormat.Epub, filePath = "/books/a.epub", pageCount = null)
internal val PDF_BOOK = KosyncBook(entityId = "book-2", libraryBookId = null, format = KosyncFormat.Pdf, filePath = "/books/b.pdf", pageCount = 5)

/** A PDF place as Parrot's reader saves it (PdfPosition.locator): href "pdf", 1-based page, totalProgression (page - 1) / pages. */
internal fun parrotPdfSnapshot(page: Int, pages: Int): ProgressSnapshot = pdfSnapshot(page, totalProgression = (page - 1).toDouble() / pages).copy(
    locator = ProgressLocator("pdf", "application/pdf", null, null, null),
    progression = 0.0,
)
