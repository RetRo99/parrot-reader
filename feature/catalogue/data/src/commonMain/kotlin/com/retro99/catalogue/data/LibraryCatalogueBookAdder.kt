package com.retro99.catalogue.data

import com.github.michaelbull.result.mapBoth
import com.retro99.base.result.AppError
import com.retro99.books.domain.BookFileOrigin
import com.retro99.books.domain.BookFileProvenance
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedAudiobookImportManager
import com.retro99.books.domain.StagedBookFile
import com.retro99.books.domain.StagedTrackFingerprint
import com.retro99.books.domain.StagedBookImportOutcome
import com.retro99.books.domain.StagedBookImportManager
import com.retro99.books.domain.StagedBookNotReadable
import com.retro99.books.domain.StagedBookProtected
import com.retro99.books.domain.StagedBookRefused
import com.retro99.catalogue.domain.AcquisitionFailureReason
import com.retro99.catalogue.domain.CatalogueBookAddResult
import com.retro99.catalogue.domain.CatalogueBookAdder
import com.retro99.catalogue.domain.StagedCatalogueBook
import com.retro99.catalogue.domain.StagedCatalogueTrack
import kotlinx.coroutines.CancellationException

/**
 * Adds a staged catalogue download through the library's own staged import, the same one the
 * file picker ends in. The library decides which book the bytes belong to: a file it already
 * holds exactly is attached to that book and nothing else about the book changes.
 *
 * [importer] is lazy: the library import sits behind the server registry, and the registry is
 * handed the queue that owns this adder.
 */
internal class LibraryCatalogueBookAdder(
    private val importer: Lazy<StagedBookImportManager>,
    /** Single-file audiobooks go through this one; null where the platform keeps no audiobooks. */
    private val audiobooks: Lazy<StagedAudiobookImportManager>? = null,
    private val activeProfileId: () -> String?,
) : CatalogueBookAdder {

    override suspend fun add(profileId: String, book: StagedCatalogueBook): CatalogueBookAddResult {
        // The library writes into the open profile. Another one being open means this
        // request's profile was closed while its file was being checked.
        requireOpen(profileId)
        val extension = book.path.substringAfterLast('.').lowercase()
        if (extension in CatalogueStagingFiles.AUDIO_EXTENSIONS) return addAudiobook(book, extension)
        return importer.value.importStagedEpub(
            StagedBookFile(
                path = book.path,
                origin = BookFileOrigin.CatalogueDownload,
                provenance = BookFileProvenance(book.sourceId, book.publicationKey, book.representationKey),
                title = book.title,
                originalContentHash = book.originalContentHash,
            ),
        ).mapBoth(
            success = { imported -> CatalogueBookAddResult.Added(imported.libraryBookId, imported.outcome == StagedBookImportOutcome.NewBook) },
            failure = { error -> CatalogueBookAddResult.Failed(error.acquisitionFailureReason()) },
        )
    }

    private suspend fun addAudiobook(book: StagedCatalogueBook, extension: String): CatalogueBookAddResult {
        val manager = audiobooks?.value ?: return CatalogueBookAddResult.Failed(AcquisitionFailureReason.Invalid)
        val title = book.title?.takeUnless { it.isBlank() } ?: book.path.substringAfterLast('/').substringBeforeLast('.')
        // The file's bytes already passed the audio check, so what the library cannot do with it is this device's (space, disk).
        val imported = if (book.moreTrackPaths.isEmpty()) {
            manager.importStagedAudiobook(book.path, extension, title)
        } else {
            manager.importStagedAudiobookTracks(listOf(book.path) + book.moreTrackPaths, title)
        }
        return imported.mapBoth(
            success = { book -> CatalogueBookAddResult.Added(book.libraryBookId, !book.alreadyOnShelf) },
            failure = { CatalogueBookAddResult.Failed(AcquisitionFailureReason.Storage) },
        )
    }

    override suspend fun settleInterruptedAdds(profileId: String) {
        requireOpen(profileId)
        importer.value.settleInterruptedImports()
    }

    override suspend fun findAddedBook(profileId: String, contentHash: String): String? {
        requireOpen(profileId)
        return importer.value.findBookOnDevice(contentHash) ?: audiobooks?.value?.findAudiobookOnDevice(contentHash)
    }

    override fun audiobookHashOf(tracks: List<StagedCatalogueTrack>): String? =
        audiobooks?.value?.contentHashOf(tracks.map { StagedTrackFingerprint(it.path.substringAfterLast('.'), it.sizeBytes, it.contentHash) })

    private fun requireOpen(profileId: String) {
        if (activeProfileId() != profileId) throw CancellationException("Profile is no longer open")
    }
}

internal fun AppError.acquisitionFailureReason(): AcquisitionFailureReason =
    when (val cause = (this as? AppError.UnknownError)?.throwable) {
        is StagedBookProtected -> AcquisitionFailureReason.Protected
        is StagedBookNotReadable -> AcquisitionFailureReason.Invalid
        is StagedBookRefused -> when (cause.reason) {
            ImportRefusal.TooLarge -> AcquisitionFailureReason.ConversionTooLarge
            ImportRefusal.ConverterFailed, ImportRefusal.NotReadable -> AcquisitionFailureReason.Storage
            else -> AcquisitionFailureReason.Invalid
        }
        else -> AcquisitionFailureReason.Storage
    }
