package com.retro99.reader.ui.service

import android.content.Context
import android.util.Log
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.translations.StringRes
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.Single
import org.readium.adapter.pdfium.document.PdfiumDocumentFactory
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.toUrl
import org.readium.r2.shared.util.resource.TransformingContainer
import org.readium.r2.shared.util.resource.TransformingResource
import org.readium.r2.shared.util.Try
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File
import resources.translations.reader_chapter_unreadable

private const val TAG = "EpubPublication"

/**
 * Android implementation of [EpubPublicationService] using Readium.
 *
 * This service manages the lifecycle of Readium's [Publication] object.
 * It opens EPUB files using Readium's streamer and provides access to the
 * publication for rendering in EpubNavigatorFragment.
 *
 * The service is scoped per reader session and should be cleaned up
 * when the reader screen is disposed.
 */
@Single(binds = [EpubPublicationService::class])
class AndroidEpubPublicationService(
    private val context: Context,
    analytics: Analytics,
    contentsFinder: EpubContentsFinder,
) : BaseEpubPublicationService(analytics, contentsFinder) {

    private val httpClient by lazy { DefaultHttpClient() }
    private val assetRetriever by lazy { AssetRetriever(context.contentResolver, httpClient) }
    private val publicationParser by lazy {
        DefaultPublicationParser(context, httpClient, assetRetriever, pdfFactory = PdfiumDocumentFactory(context))
    }
    private val publicationOpener by lazy { PublicationOpener(publicationParser) }

    // Passed to open(), not the PublicationOpener constructor: Readium 3.4.0's open() never calls the constructor's callback.
    private fun repairHtml(unreadableMessage: String): Publication.Builder.() -> Unit = {
            container = TransformingContainer(container) { href, resource ->
                val extension = href.toString().substringAfterLast('.', "").lowercase()
                // A linked stylesheet can carry a min-width wider than the page too (QA-BUG-0725).
                if (extension == "css") return@TransformingContainer TransformingResource(resource) { bytes -> Try.success(capCssBytes(bytes)) }
                if (extension !in setOf("html", "htm", "xhtml")) return@TransformingContainer resource
                TransformingResource(resource) { bytes ->
                    Try.success(normalizeEpubChapter(bytes, unreadableMessage) { Log.w(TAG, "Malformed EPUB resource rebuilt or replaced: $href") })
                }
            }
    }

    override suspend fun openPublication(
        filePath: String,
        serverId: String,
        bookUuid: String,
        bookType: BookType,
    ): AppResult<EpubPublication> =
        withContext(Dispatchers.IO) {
            try {
                val file = File(filePath)
                if (!file.exists()) {
                    // No path: it would reach the screen and analytics. The reader says "Not on this phone".
                    analytics.logException(
                        Exception("Ebook file not found"),
                        DiagnosticContext(screen = "reader", operation = "open_publication", outcome = "failed"),
                    )
                    return@withContext Err(AppError.NotFoundError("Ebook file not found"))
                }

                val url = file.toUrl(isDirectory = false)
                val asset = assetRetriever.retrieve(url).getOrElse { error ->
                    // Don't log file path for privacy - only log book UUID
                    analytics.logException(
                        Exception("Asset retrieval failed: ${error.message}"),
                        DiagnosticContext(screen = "reader", operation = "retrieve_publication_asset", outcome = "failed"),
                    )
                    return@withContext createError("Failed to retrieve ebook asset: ${error.message}")
                }

                val openedPublication = publicationOpener.open(asset, allowUserInteraction = false, onCreatePublication = repairHtml(getString(StringRes.reader_chapter_unreadable)))
                    .getOrElse { error ->
                        // Don't log file path for privacy - only log book UUID
                        analytics.logException(
                            Exception("Publication open failed: ${error.message}"),
                            DiagnosticContext(screen = "reader", operation = "open_publication", outcome = "failed"),
                        )
                        return@withContext createError("Failed to open ebook: ${error.message}")
                    }

                Ok(
                    EpubPublication(
                        openedPublication,
                        serverId,
                        bookUuid,
                        bookType,
                    ).withFoundContents(filePath, openedPublication.readingOrder.map { it.href.toString() })
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                createError("Error opening ebook: ${e.message}")
            }
        }
}
