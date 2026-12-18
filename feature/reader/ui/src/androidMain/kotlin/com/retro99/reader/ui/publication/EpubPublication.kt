package com.retro99.reader.ui.publication

import com.retro99.reader.ui.playback.mediaArtwork
import com.retro99.reader.ui.playback.toMediaArtwork
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.isNarratedEpub
import com.retro99.reader.ui.model.TocItemUiModel
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.cover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

// The one narration rule (lib/epub isNarratedEpub), as at import.
private fun Publication.hasMediaOverlays(): Boolean = isNarratedEpub(
    durationSeconds = metadata.duration,
    resourceMediaTypes = resources.map { it.mediaType?.toString().orEmpty() },
    resourceHrefs = resources.map { it.href.toString() },
)

/**
 * Android implementation of EpubPublication.
 * Wraps Readium's Publication object.
 *
 * Note: Reader settings and position are managed separately in [PublicationState],
 * which wraps this class and allows settings/position to be updated via `.copy()`.
 */
actual class EpubPublication(
    internal val publication: Publication,
    actual val serverId: String,
    actual val bookUuid: String,
    actual val bookType: BookType = BookType.EBOOK,
) : KoinComponent {

    private val analytics: Analytics by inject()

    /**
     * Whether this publication has media overlays (audio narration).
     * Uses the extension function from ReadiumPublicationExt.kt for consistent detection logic.
     */
    actual val hasMediaOverlays: Boolean
        get() = publication.hasMediaOverlays()

    actual val language: String?
        get() = publication.metadata.language?.code

    /**
     * The table of contents for this publication.
     * Converts Readium's Link-based TOC to a flat list with level information.
     */
    actual val tableOfContents: List<TocItemUiModel>
        get() = foundContents ?: ownTableOfContents

    actual var foundContents: List<TocItemUiModel>? = null

    actual val ownTableOfContents: List<TocItemUiModel>
        get() = publication.tableOfContents.flatMapIndexed { _, link ->
            link.toTocItems(level = 0)
        }

    private fun Link.toTocItems(level: Int): List<TocItemUiModel> {
        val flattenedChildren = children.flatMap { it.toTocItems(level + 1) }
        val item = TocItemUiModel(
            href = href.toString(),
            title = title?.let(::tocTitle) ?: href.toString(),
            level = level,
            children = flattenedChildren,
        )
        // Return flat list: this item followed by flattened children
        return listOf(item) + flattenedChildren
    }

    /**
     * The cover as media artwork for the playback notification, lock screen and media
     * widgets: small enough for media metadata (at most 256 KB, long side at most 512 px,
     * RA-38). Null if there is no cover or loading fails. Decoded off the main thread.
     */
    suspend fun cover(): ByteArray? {
        return try {
            withContext(Dispatchers.Default) {
                // Same bounded decode as AndroidEpubMetadataExtractor.boundedCover: Readium's cover() decodes whole.
                publication.linkWithRel("cover")?.let { link -> publication.get(link)?.read()?.getOrNull() }
                    ?.let { bytes -> mediaArtwork(bytes, "EpubPublication") }
                    ?: publication.cover()?.toMediaArtwork("EpubPublication")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            analytics.logException(e, DiagnosticContext(screen = "reader", operation = "load_cover", outcome = "failed"))
            null
        }
    }
}

