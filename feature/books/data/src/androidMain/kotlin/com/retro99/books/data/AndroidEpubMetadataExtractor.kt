package com.retro99.books.data

import android.content.Context
import android.graphics.Bitmap
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.decodeCoverBitmap
import com.retro99.base.toPngBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single
import android.os.ParcelFileDescriptor
import com.retro99.books.domain.StagedBookProtected
import com.shockwave.pdfium.PdfPasswordException
import com.shockwave.pdfium.PdfiumCore
import org.readium.adapter.pdfium.document.PdfiumDocumentFactory
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.cover
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Android implementation of [EpubMetadataExtractor] using Readium.
 */
@Single(binds = [EpubMetadataExtractor::class])
class AndroidEpubMetadataExtractor(
    private val context: Context,
    private val analytics: Analytics,
) : EpubMetadataExtractor {

    private val httpClient by lazy { DefaultHttpClient() }
    internal val assetRetriever by lazy { AssetRetriever(context.contentResolver, httpClient) }
    private val publicationParser by lazy {
        DefaultPublicationParser(context, httpClient, assetRetriever, pdfFactory = PdfiumDocumentFactory(context))
    }
    internal val publicationOpener by lazy { PublicationOpener(publicationParser) }

    override suspend fun extractMetadata(filePath: String): AppResult<EpubMetadata> =
        withContext(Dispatchers.IO) {
            try {
                val file = File(filePath)
                if (!file.exists()) {
                    return@withContext Err(
                        AppError.UnknownError(Throwable("EPUB file not found: $filePath"))
                    )
                }

                if (file.extension.equals("pdf", ignoreCase = true) && file.isPasswordProtectedPdf()) {
                    return@withContext Err(AppError.UnknownError(StagedBookProtected(passwordProtected = true)))
                }

                val url = file.toUrl(isDirectory = false)
                val asset = assetRetriever.retrieve(url).getOrElse { error ->
                    analytics.logException(
                        Exception("Asset retrieval failed: ${error.message}"),
                        DiagnosticContext(operation = "retrieve_publication_asset", outcome = "failed"),
                    )
                    return@withContext Err(
                        AppError.UnknownError(Throwable("Failed to retrieve EPUB asset: ${error.message}"))
                    )
                }

                val publication = publicationOpener.open(asset, allowUserInteraction = false)
                    .getOrElse { error ->
                        analytics.logException(
                            Exception("Publication open failed: ${error.message}"),
                            DiagnosticContext(operation = "open_publication", outcome = "failed"),
                        )
                        return@withContext Err(
                            AppError.UnknownError(Throwable("Failed to open EPUB: ${error.message}"))
                        )
                    }

                val metadata = publication.metadata
                val title = metadata.title.orEmpty()
                val author = metadata.authors.firstOrNull()?.name
                val description = metadata.description
                val publicationDate = metadata.published?.toString()
                val isbn = isbnFromIdentifier(metadata.identifier)

                // Extract cover image
                val coverBytes = try {
                    publication.boundedCover()?.toPngBytes()
                } catch (e: Exception) {
                    analytics.logException(e, DiagnosticContext(operation = "extract_cover", outcome = "failed"))
                    null
                }

                // Detect media overlays (readaloud capability)
                val hasMediaOverlays = try {
                    publication.hasMediaOverlays()
                } catch (e: Exception) {
                    analytics.logException(e, DiagnosticContext(operation = "detect_media_overlays", outcome = "failed"))
                    false
                }

                // Close the publication after extracting metadata
                publication.close()

                Ok(
                    EpubMetadata(
                        title = title,
                        author = author,
                        description = description,
                        coverBytes = coverBytes,
                        hasMediaOverlays = hasMediaOverlays,
                        publicationDate = publicationDate,
                        isbn = isbn,
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                analytics.logException(e, DiagnosticContext(operation = "extract_metadata", outcome = "failed"))
                Err(AppError.UnknownError(e))
            }
        }

    /** PDFium needs a password to open it; a PDF with only an owner password opens and is not protected. */
    private fun File.isPasswordProtectedPdf(): Boolean {
        val core = PdfiumCore(context)
        return try {
            ParcelFileDescriptor.open(this, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                core.closeDocument(core.newDocument(fd, null))
            }
            false
        } catch (e: PdfPasswordException) {
            true
        }
    }
}

/** The cover link's picture decoded downsampled; Readium's own cover() decodes it whole. A PDF has no cover link: its first page renders at page size. */
internal suspend fun Publication.boundedCover(): Bitmap? =
    linkWithRel("cover")?.let { link -> get(link)?.read()?.getOrNull() }?.let(::decodeCoverBitmap) ?: cover()
