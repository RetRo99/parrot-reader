package com.retro99.reader.ui.service

import com.github.michaelbull.result.Err
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.publication.foundContentsFor
import com.retro99.translations.StringRes
import co.touchlab.kermit.Logger
import org.jetbrains.compose.resources.getString
import resources.translations.reader_contents_section
import kotlin.time.TimeSource

/**
 * Base implementation of [EpubPublicationService] that provides shared utilities.
 *
 * This abstract class handles common logic for both Android and iOS implementations,
 * including error logging and result creation.
 *
 * Platform-specific implementations should extend this class and implement the
 * publication lifecycle methods.
 */
abstract class BaseEpubPublicationService(
    protected val analytics: Analytics,
    private val contentsFinder: EpubContentsFinder? = null,
) : EpubPublicationService {

    /**
     * toc-fallback: when the book's own contents are useless, the chapters Parrot finds in the
     * text become [EpubPublication.tableOfContents]. [readingOrder] is the reader's spelling of
     * the files. The time it took is logged (tag TocFallback) to keep opening fast.
     */
    protected suspend fun EpubPublication.withFoundContents(filePath: String, readingOrder: List<String>): EpubPublication {
        val started = TimeSource.Monotonic.markNow()
        val found = foundContentsFor(ownTableOfContents, filePath, readingOrder, contentsFinder) { number ->
            getString(StringRes.reader_contents_section, number)
        } ?: return this
        foundContents = found
        Logger.i(tag = "TocFallback") { "found ${found.size} chapters in ${started.elapsedNow().inWholeMilliseconds} ms" }
        return this
    }

    /**
     * Creates an error result with the given message and logs it to analytics.
     *
     * @param message The error message
     * @return An [AppResult] containing the error
     */
    protected fun <T> createError(message: String): AppResult<T> {
        analytics.logException(
            throwable = Throwable(message),
            context = DiagnosticContext(screen = "reader", operation = "open_publication", outcome = "failed"),
        )
        return Err(AppError.UnknownError(Throwable(message)))
    }
}

