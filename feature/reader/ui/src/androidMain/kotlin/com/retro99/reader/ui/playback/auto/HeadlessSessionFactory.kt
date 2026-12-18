package com.retro99.reader.ui.playback.auto

import android.content.Context
import android.util.Log
import androidx.media3.exoplayer.ExoPlayer
import com.github.michaelbull.result.getOrElse
import com.retro99.analytics.api.Analytics
import com.retro99.base.book.DropboxChapterRef
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.toBookDomainModel
import com.retro99.epub.implementation.smil.SmilParser
import com.retro99.reader.data.source.EbookFileDownloader
import com.retro99.reader.domain.usecase.PropagateToLinkedCopiesUseCase
import com.retro99.reader.domain.usecase.SaveReadingProgressUseCase
import com.retro99.reader.ui.media.DynamicPublicationDataSourceFactory
import com.retro99.reader.ui.media.HeadlessBookMetadata
import com.retro99.reader.ui.media.HeadlessMediaOverlayPlayer
import com.retro99.reader.ui.media.PublicationSmilContentProvider
import com.retro99.reader.ui.media.smil.SmilChapterIndex
import com.retro99.reader.ui.media.smil.SmilClipCache
import com.retro99.reader.ui.media.smil.SmilClipRepository
import com.retro99.reader.ui.media.smil.SmilLoadingManager
import com.retro99.reader.ui.media.smil.SmilQuickScanner
import com.retro99.preferences.api.Preferences
import com.retro99.reader.domain.model.toPositionDomainModel
import com.retro99.reader.ui.playback.loadMediaArtwork
import com.retro99.reader.ui.reader.NarrationFilePlace
import com.retro99.reader.ui.service.EpubPublicationService
import com.retro99.sync.domain.usecase.SyncNowUseCase
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.io.File

private const val TAG = "čič123"

/**
 * Factory for creating [HeadlessPlaybackSession] instances.
 *
 * This factory handles all the setup required for headless (Android Auto) playback:
 * 1. Resolve the device copy or download a server ebook
 * 2. Open the EPUB publication
 * 3. Load saved reading position
 * 4. Create SMIL loading components
 * 5. Initialize the playback session
 *
 * Registered as @Single since it's stateless and can be shared.
 */
@Single
class HeadlessSessionFactory(
    @Provided private val publicationService: EpubPublicationService,
    @Provided private val repositoryProvider: AuthenticatedRepositoryProvider,
    @Provided private val ebookFileDownloader: EbookFileDownloader,
    @Provided private val saveProgressUseCase: SaveReadingProgressUseCase,
    @Provided private val propagateToLinkedCopiesUseCase: PropagateToLinkedCopiesUseCase,
    @Provided private val syncNowUseCase: SyncNowUseCase,
    @Provided private val smilParser: SmilParser,
    @Provided private val quickScanner: SmilQuickScanner,
    @Provided private val clipRepository: SmilClipRepository,
    @Provided private val analytics: Analytics,
    @Provided private val dataSourceFactory: DynamicPublicationDataSourceFactory,
    @Provided private val context: Context,
    @Provided private val preferences: Preferences,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val installationDeviceIdentity: InstallationDeviceIdentity,
) {

    /**
     * Creates a headless playback session for the specified book.
     *
     * @param serverId The server ID
     * @param bookUuid The book UUID
     * @param exoPlayer The ExoPlayer instance from MediaPlaybackService
     * @return A configured HeadlessPlaybackSession, or null if creation failed
     */
    suspend fun createSession(
        serverId: String,
        bookUuid: String,
        exoPlayer: ExoPlayer,
        pairedRecordings: Boolean = false,
        downloadedOnly: Boolean = false,
    ): HeadlessPlaybackSession? {
        Log.d(TAG, "HeadlessSessionFactory: Creating session for book=$bookUuid")

        // 1. Get book info and ebook path
        val booksRepo = repositoryProvider.getBooksRepository(serverId)
        if (booksRepo == null) {
            Log.e(TAG, "HeadlessSessionFactory: Server not found: $serverId")
            return null
        }

        val book = booksRepo.getBook(bookUuid).first().getOrElse { null }
        if (book == null) {
            Log.e(TAG, "HeadlessSessionFactory: Book not found: $bookUuid")
            return null
        }

        val (localEbookPath, bookType) = if (book.isLocal) {
            val libraryBook = book.toBookDomainModel() as BookDomainModel.LibraryBook
            findLibraryEpub(libraryBook) ?: run {
                Log.e(TAG, "HeadlessSessionFactory: No EPUB for this book on the device")
                return null
            }
        } else {
            val path = ebookFileDownloader.getCachedEbookPath(bookUuid, BookType.READALOUD) ?: run {
                if (downloadedOnly) return null
                Log.d(TAG, "HeadlessSessionFactory: Downloading ebook for $bookUuid")
                ebookFileDownloader.downloadEbook(
                    ebookFilePath = book.readaloudFilepath ?: book.ebookFilepath ?: "",
                    bookUuid = bookUuid,
                    bookType = BookType.READALOUD,
                    serverId = serverId,
                ).getOrElse {
                    Log.e(TAG, "HeadlessSessionFactory: Failed to download ebook")
                    return null
                }
            }
            path to BookType.READALOUD
        }

        // 3. Open the EPUB publication
        Log.d(TAG, "HeadlessSessionFactory: Opening EPUB publication")
        val publication = publicationService.openPublication(
            filePath = localEbookPath,
            serverId = serverId,
            bookUuid = bookUuid,
            bookType = bookType,
        ).getOrElse { null }

        if (publication == null) {
            Log.e(TAG, "HeadlessSessionFactory: Failed to open publication")
            return null
        }

        // 4. Get saved reading position
        val narrationFileKey = NarrationFilePlace.key(userRegistry.getActiveProfileIdOrDefault(), serverId, bookUuid)
        val readerRepo = repositoryProvider.getReaderRepository(serverId)
        val read = if (downloadedOnly) readerRepo?.getLocalPosition(bookUuid) else readerRepo?.getPosition(bookUuid)
        val savedPosition = read?.getOrElse { null }
        // A Dropbox place pulled before this phone had the book names its chapter by a reference (QA-BUG-0561).
        val initialChapterHref = savedPosition?.locatorHref?.let { href ->
            DropboxChapterRef.fileOf(href, publication.publication.readingOrder.map { link -> link.href.toString() })
        }
        val initialPositionMs = savedPosition?.audioTimestampMs
        val initialAudioFile = savedPosition?.observedAt?.let { observedAt ->
            val stored = preferences.getStringOrNull(narrationFileKey) ?: return@let null
            NarrationFilePlace.fileForLocalSave(
                stored, initialChapterHref, initialPositionMs, observedAt, savedPosition.sourceDeviceId,
                installationDeviceIdentity.getOrCreate().id,
            )
        }

        // 5. Configure data source factory for this publication
        dataSourceFactory.setPublication(publication.publication)

        // 6. Create SMIL components (not from Koin - manually instantiated for headless use)
        val smilContentProvider = PublicationSmilContentProvider(publication, analytics)
        val smilChapterIndex = SmilChapterIndex()
        val smilClipCache = SmilClipCache()
        val smilLoadingManager = SmilLoadingManager(
            smilParser = smilParser,
            quickScanner = quickScanner,
            analytics = analytics,
            index = smilChapterIndex,
            cache = smilClipCache,
            clipRepository = clipRepository,
            contentProvider = smilContentProvider,
        )

        val pairedPlace = if (pairedRecordings) {
            val chapter = initialChapterHref?.let(quickScanner::normalizeChapterHref)
            val clips = chapter?.takeIf { href ->
                publication.publication.readingOrder.any { quickScanner.normalizeChapterHref(it.href.toString()) == href }
            }?.let { smilLoadingManager.getClipsForChapter(it) }.orEmpty().filter { clip ->
                quickScanner.normalizeChapterHref(clip.textSrc) == chapter && clip.audioSrc.isNotBlank()
            }
            pairedNarrationPlace(savedPosition?.toPositionDomainModel(), chapter?.takeIf { clips.isNotEmpty() },
                initialAudioFile != null && clips.any { it.audioSrc == initialAudioFile })
        } else null
        val resume = if (pairedPlace == null) savedPosition?.toPositionDomainModel() else pairedPlace.resumeFrom

        val resumeChapter = if (pairedPlace == null) initialChapterHref else resume?.locatorHref
        val maySave = pairedPlace == null || pairedPlace.maySave && read?.isOk == true
        Log.d("ParrotAuto", "Narration resume chapter=${resumeChapter != null} offset=${resume?.audioTimestampMs} maySave=$maySave")

        // 7. Download cover artwork for Android Auto display
        val coverArtwork = loadMediaArtwork(context, book.coverUrl, TAG)
        Log.d(TAG, "HeadlessSessionFactory: Cover artwork=${coverArtwork?.size ?: 0} bytes")

        // 8. Create book metadata for notifications
        val bookMetadata = HeadlessBookMetadata(
            title = book.title,
            author = book.authors.joinToString(", "),
            coverArtwork = coverArtwork,
        )

        // 9. Create HeadlessMediaOverlayPlayer
        val headlessPlayer = HeadlessMediaOverlayPlayer(
            epubPublication = publication,
            analytics = analytics,
            smilLoadingManager = smilLoadingManager,
            exoPlayer = exoPlayer,
            bookMetadata = bookMetadata,
        )

        // 10. Create and return the session
        Log.d(TAG, "HeadlessSessionFactory: Session created successfully")
        return HeadlessPlaybackSession(
            serverId = serverId,
            bookUuid = bookUuid,
            bookTitle = book.title,
            coverUrl = book.coverUrl,
            publication = publication,
            player = headlessPlayer,
            smilLoadingManager = smilLoadingManager,
            saveProgressUseCase = saveProgressUseCase,
            propagateToLinkedCopiesUseCase = propagateToLinkedCopiesUseCase,
            syncNowUseCase = syncNowUseCase,
            analytics = analytics,
            exoPlayer = exoPlayer,
            initialChapterHref = resumeChapter,
            initialPositionMs = resume?.audioTimestampMs,
            initialProgression = resume?.progression,
            initialAudioFile = initialAudioFile.takeIf { resume?.audioTimestampMs != null },
            savePlace = maySave,
            rememberNarrationFile = { preferences.putString(narrationFileKey, it) },
        )
    }

    private suspend fun findLibraryEpub(book: BookDomainModel.LibraryBook): Pair<String, BookType>? =
        withContext(Dispatchers.IO) {
            val readaloud = book.deviceFilePath(BookType.READALOUD)?.takeIf { File(it).isFile }
            if (readaloud != null) return@withContext readaloud to BookType.READALOUD

            val ebookKind = book.mediaResources.firstOrNull { it.mediaType == BookType.EBOOK.value }?.kind
            if (BookKind.fromValue(ebookKind) != BookKind.EPUB) return@withContext null
            book.deviceFilePath(BookType.EBOOK)?.takeIf { File(it).isFile }?.let { it to BookType.EBOOK }
        }
}
