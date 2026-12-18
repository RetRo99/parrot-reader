package com.retro99.reader.ui.publication

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.bridge.EpubReaderBridge
import com.retro99.reader.ui.bridge.bookLanguage
import com.retro99.reader.ui.model.TocItemUiModel

/**
 * EpubPublication on iPhone and web: wraps the [EpubReaderBridge] (Readium Swift or Readium TS).
 *
 * Note: Reader settings and position are managed separately in [PublicationState],
 * which wraps this class and allows settings/position to be updated via `.copy()`.
 */
actual class EpubPublication(
    internal val bridge: EpubReaderBridge,
    actual val serverId: String,
    actual val bookUuid: String,
    actual val bookType: BookType = BookType.EBOOK,
    /** The EPUB on disk; read aloud reads chapter text and the spine from it. */
    val filePath: String? = null,
) {

    /**
     * Whether this publication has media overlays (audio narration).
     */
    actual val hasMediaOverlays: Boolean
        get() = bridge.hasMediaOverlays()

    actual val language: String? get() = bookLanguage()

    /**
     * The table of contents for this publication.
     * Delegates to the Swift bridge to get the TOC from Readium.
     */
    actual val tableOfContents: List<TocItemUiModel>
        get() = foundContents ?: ownTableOfContents

    actual var foundContents: List<TocItemUiModel>? = null

    actual val ownTableOfContents: List<TocItemUiModel>
        get() = bridge.getTableOfContents().map { tocItem ->
            TocItemUiModel(
                href = tocItem.href,
                title = tocTitle(tocItem.title),
                level = tocItem.level,
                children = emptyList(), // Flat list, children are separate entries
            )
        }
}
