package com.retro99.home.ui.navigation

import androidx.navigation3.runtime.NavKey
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.reader.ui.reader.ReaderBackPlace
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Interface for destinations that control bottom navigation bar visibility.
 * Implement this interface and override [showBottomBar] to return `false`
 * for full-screen destinations like readers.
 */
interface BottomBarDestination {
    /**
     * Whether the bottom navigation bar should be visible when this destination is displayed.
     * Default is `true`.
     */
    val showBottomBar: Boolean
        get() = true
}

@Serializable
sealed interface HomeDestination : NavKey, BottomSheetDestination, BottomBarDestination {

    /** The Home tab's screen: for now the "continue reading" content (run A4 builds the real Home). */
    @Serializable
    data object HomeScreen : HomeDestination

    /** The You tab's screen: Statistics and Settings (run A7 adds Sync & sources). */
    @Serializable
    data object You : HomeDestination

    @Serializable
    data object BooksList : HomeDestination

    /** A Library visit above the current page. A local id opens temporary All books and focuses that edition. */
    @Serializable
    data class LibraryVisit(val libraryBookId: String? = null) : HomeDestination

    @Serializable
    data object SeriesList : HomeDestination

    /** Redesign A6: the full-screen Add books page that Library's + opens. */
    @Serializable
    data object AddBooks : HomeDestination {
        @Transient
        override val showBottomBar: Boolean = false
    }

    @Serializable
    data class BookDetail(
        val serverId: String,
        val bookUuid: String,
    ) : HomeDestination

    /** "Edit details" (WP6): the reader's own title, author, series, cover and description. */
    @Serializable
    data class EditDetails(
        val serverId: String,
        val bookUuid: String,
    ) : HomeDestination {
        @Transient
        override val showBottomBar: Boolean = false
    }

    /** "Same book as…": pick a book on another server to link this book to. */
    @Serializable
    data class LinkPicker(
        val serverId: String,
        val bookUuid: String,
    ) : HomeDestination

    /** "Reading positions": every linked copy's position, and applying one to others. */
    @Serializable
    data class Positions(
        val serverId: String,
        val bookUuid: String,
        val bookTitle: String = "",
    ) : HomeDestination

    /** "Same book?": review books that may be the same across servers. */
    @Serializable
    data object LinkReview : HomeDestination

    @Serializable
    data class NotesHighlights(val bookKey: String? = null) : HomeDestination

    @Serializable
    data class SeriesDetail(
        val seriesUuid: String,
        val seriesName: String,
    ) : HomeDestination

    @Serializable
    data class Reader(
        val serverId: String,
        val bookUuid: String,
        val bookType: BookType,
        val isLastBookOnLaunch: Boolean = false,
        val readerOpenEntryPoint: String? = null,
        val readerOpenCorrelationId: String? = null,
        /** Book detail already asked about a newer linked copy: the reader asks nothing. */
        val linkedResumeResolved: Boolean = false,
        val listenMode: Boolean = false,
        /** Home's Listen on an ebook: the device voice reads it, not narration. */
        val listenWithDeviceVoice: Boolean = false,
        val showListeningControls: Boolean = false,
    ) : HomeDestination {
        @Transient
        override val showBottomBar: Boolean = false
    }

    @Serializable
    data object Settings : HomeDestination {
        @Transient
        override val showBottomBar: Boolean = false
    }

    @Serializable
    data object AppSettings : HomeDestination

    /** One section of Settings, from its address or the wide web section list ([SettingsSection]). */
    @Serializable
    data class SettingsSectionPage(val section: SettingsSection) : HomeDestination

    /** Recaps settings as a page (wide web); elsewhere they open as a sheet from Settings. */
    @Serializable
    data object RecapSettings : HomeDestination

    @Serializable
    data object ServerManagement : HomeDestination

    @Serializable
    data object SyncAndBackup : HomeDestination

    @Serializable
    data object Diagnostics : HomeDestination

    /** Settings → Parrot Cloud → Prepared audio (design/CLOUD_PREPARED_AUDIO_DESIGN.md). */
    @Serializable
    data object CloudPreparedAudio : HomeDestination

    /** Settings → Readwise: connect, send, disconnect (design/READWISE_DESIGN.md). */
    @Serializable
    data object Readwise : HomeDestination

    /** Settings → Library & sync → Hardcover: paste a token, switch sending on or off, disconnect. */
    @Serializable
    data object Hardcover : HomeDestination

    /** Settings → Library & sync → KOReader sync: add the account, see its state, turn it off, remove it. */
    @Serializable
    data object KosyncSync : HomeDestination

    @Serializable
    data object Statistics : HomeDestination

    /** Connect Dropbox, reconnect it ([reconnectServerId]) or pick its folder ([pickServerId]). */
    @Serializable
    data class Dropbox(val reconnectServerId: String? = null, val pickServerId: String? = null, val forAudio: Boolean = false) : HomeDestination

    /** "Connect a source": what each kind of source needs, before its form. */
    @Serializable
    data object ConnectSource : HomeDestination {
        @Transient
        override val showBottomBar: Boolean = false
    }

    /** The add form of one catalogue, or of a WebDAV server when [webdav]. */
    @Serializable
    data class AddCatalogue(val webdav: Boolean = false) : HomeDestination {
        @Transient
        override val showBottomBar: Boolean = false
    }

    /** "Free books": the classics and the free catalogues to start with. */
    @Serializable
    data object CatalogueSources : HomeDestination

    /** One preset of Free books, open on its own page: a route, so Back returns to the list. [presetId] is the shipped preset's id. */
    @Serializable
    data class FreeBooksPreset(val presetId: String) : HomeDestination {
        init { requireCatalogueRouteArgument(presetId) }
    }

    /**
     * One page of a catalogue. [targetRef] is a short in-memory reference to the page, or null
     * for the catalogue's first page. Never the page's address: it can hold a key (plan §10.6).
     */
    @Serializable
    data class CatalogueBrowse(
        val sourceId: String,
        val targetRef: String? = null,
    ) : HomeDestination {
        init {
            requireCatalogueRouteArgument(sourceId)
            targetRef?.let(::requireCatalogueRouteArgument)
        }
    }

    /** A book's page in a catalogue. [publicationRef] is a short in-memory reference, as above. */
    @Serializable
    data class CataloguePublication(
        val sourceId: String,
        val publicationRef: String,
    ) : HomeDestination {
        init {
            requireCatalogueRouteArgument(sourceId)
            requireCatalogueRouteArgument(publicationRef)
        }
    }

    /** Downloads from catalogues: running, waiting, failed and just finished. */
    @Serializable
    data object CatalogueDownloads : HomeDestination

    /** Only the catalogue id is restored, never its address or account details. */
    @Serializable
    data class CatalogueSettings(val sourceId: String, val editAccount: Boolean = false) : HomeDestination {
        init { requireCatalogueRouteArgument(sourceId) }
    }

    /** These pages have no web address of their own: the address bar keeps the page that opened them. */
    val staysAtOpenersAddress: Boolean
        get() = this is ConnectSource || this is AddCatalogue

    /** The wide web keeps its site header over these pages although the tab bar is hidden on them (D11). */
    val keepsSiteHeader: Boolean
        get() = this is AddBooks || this is ConnectSource || this is AddCatalogue

    /**
     * Destinations where the floating continue-reading bubble must stay hidden:
     * settings-style screens (it would cover rows, toggles, and buttons) and the
     * book detail screen (it would cover the progress bar it duplicates).
     */
    val hidesContinueBubble: Boolean
        get() = this is Settings ||
            this is HomeScreen ||
            this is You ||
            this is AppSettings ||
            this is SettingsSectionPage ||
            this is RecapSettings ||
            this is ServerManagement ||
            this is SyncAndBackup ||
            this is Diagnostics ||
            this is Readwise ||
            this is Hardcover ||
            this is CloudPreparedAudio ||
            this is Statistics ||
            this is AddBooks ||
            this is BookDetail ||
            this is EditDetails ||
            this is LinkPicker ||
            this is Positions ||
            this is LinkReview ||
            this is NotesHighlights ||
            this is CatalogueSources ||
            this is FreeBooksPreset ||
            this is ConnectSource ||
            this is AddCatalogue ||
            this is CatalogueBrowse ||
            this is CataloguePublication ||
            this is CatalogueDownloads
            || this is CatalogueSettings
            || this is Dropbox
            || this is KosyncSync
}

/**
 * A catalogue route argument is an id or a reference: letters, digits, "-" and "_", at most 64.
 * That shape cannot hold an address or account details, so neither can end up in saved
 * navigation state. The refused value is not repeated in the message.
 */
private fun requireCatalogueRouteArgument(value: String) {
    require(value.length in 1..MAX_CATALOGUE_ROUTE_ARGUMENT_LENGTH && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }) {
        "A catalogue route takes an id or a reference, not an address"
    }
}

private const val MAX_CATALOGUE_ROUTE_ARGUMENT_LENGTH = 64

/** The book a page belongs to (server id to book uuid); null for pages of no one book. */
internal fun HomeDestination.bookKey(): Pair<String, String>? = when (this) {
    is HomeDestination.BookDetail -> serverId to bookUuid
    is HomeDestination.EditDetails -> serverId to bookUuid
    is HomeDestination.LinkPicker -> serverId to bookUuid
    is HomeDestination.Positions -> serverId to bookUuid
    is HomeDestination.Reader -> serverId to bookUuid
    // One book's notes are keyed by its saved-items key; a library book's is "library:<uuid>".
    is HomeDestination.NotesHighlights -> bookKey?.let(CopyKey::parse)
        ?.takeIf { it.source == CopySource.Library }?.let { LOCAL_SERVER_ID to it.id }
    else -> null
}

/**
 * True when the book last read is a library book of this device that is no longer in [libraryIds]
 * (deleted, or removed by sync): the start shows the Library, not its reader. A book whose row survives but whose
 * file vanished is not detected here (QA-BUG register).
 */
internal fun lastBookIsGone(serverId: String, bookUuid: String, libraryIds: Set<String>): Boolean =
    serverId == LOCAL_SERVER_ID && bookUuid !in libraryIds

/** Returns whether this destination already restores the requested Reader route. */
internal fun HomeDestination?.isReaderFor(
    serverId: String,
    bookUuid: String,
    bookType: BookType,
): Boolean {
    val reader = this as? HomeDestination.Reader ?: return false
    return reader.serverId == serverId &&
        reader.bookUuid == bookUuid &&
        reader.bookType == bookType
}

/** Returns whether the restored matching Reader owns the pending last-book outcome. */
internal fun HomeDestination?.isLastBookLaunchReaderFor(
    serverId: String,
    bookUuid: String,
    bookType: BookType,
): Boolean {
    val reader = this as? HomeDestination.Reader ?: return false
    return reader.isLastBookOnLaunch && reader.isReaderFor(serverId, bookUuid, bookType)
}

/** What the reader's back button names when this destination is under it on the back stack. */
internal fun HomeDestination?.readerBackPlace(): ReaderBackPlace = when (this) {
    HomeDestination.BooksList -> ReaderBackPlace.LIBRARY
    is HomeDestination.BookDetail -> ReaderBackPlace.BOOK
    else -> ReaderBackPlace.OTHER
}
