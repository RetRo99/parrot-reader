package com.retro99.books.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.StagedBookProtected
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import org.koin.core.annotation.Single
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.PDFKit.PDFDocument
import platform.Foundation.dataWithContentsOfFile
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalForeignApi::class)
@Single(binds = [EpubMetadataExtractor::class])
class IosEpubMetadataExtractor : EpubMetadataExtractor {

    override suspend fun extractMetadata(filePath: String): AppResult<EpubMetadata> {
        // As on Android, a PDF that needs a password to open is refused, not imported unreadable.
        if (isPasswordProtectedPdf(filePath)) return Err(AppError.UnknownError(StagedBookProtected(passwordProtected = true)))
        val bridge = EpubMetadataBridgeRegistry.getBridge()
            ?: return Ok(NO_METADATA)

        return suspendCoroutine { continuation ->
            bridge.extractMetadata(filePath) { result ->
                if (result == null) {
                    continuation.resume(Ok(NO_METADATA))
                } else {
                    val coverBytes = result.coverFilePath?.let { path ->
                        readPngFile(path)
                    }
                    continuation.resume(
                        Ok(
                            EpubMetadata(
                                title = result.title,
                                author = result.author,
                                description = result.description,
                                coverBytes = coverBytes,
                                hasMediaOverlays = result.hasMediaOverlays,
                                publicationDate = result.publicationDate,
                                isbn = isbnFromIdentifier(result.identifier),
                            )
                        )
                    )
                }
            }
        }
    }

    /** PDFKit opens a PDF with an empty password itself, so an owner-password-only PDF stays unlocked. */
    internal fun isPasswordProtectedPdf(filePath: String): Boolean =
        // The constructor fails for a file PDFKit can't open: not a PDF, so not protected.
        runCatching { PDFDocument(uRL = NSURL.fileURLWithPath(filePath)).isLocked() }.getOrDefault(false)

    private fun readPngFile(path: String): ByteArray? {
        val nsData = NSData.dataWithContentsOfFile(path) ?: return null
        val length = nsData.length.toInt()
        if (length == 0) return ByteArray(0)
        val ptr = nsData.bytes?.reinterpret<ByteVar>() ?: return null
        return ptr.readBytes(length)
    }
}

// No title here: bookTitle (StagedBookImporter) then takes the catalogue's or the picked file's name.
private val NO_METADATA = EpubMetadata(
    title = "",
    author = null,
    description = null,
    coverBytes = null,
    hasMediaOverlays = false,
    publicationDate = null,
)
