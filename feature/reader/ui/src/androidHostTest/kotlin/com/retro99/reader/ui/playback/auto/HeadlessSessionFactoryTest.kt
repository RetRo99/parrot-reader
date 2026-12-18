package com.retro99.reader.ui.playback.auto

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.SmilClip
import com.retro99.epub.implementation.smil.SmilParser
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.data.source.EbookFileDownloader
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.toServerPosition
import com.retro99.reader.domain.usecase.PropagateToLinkedCopiesUseCase
import com.retro99.reader.domain.usecase.SaveReadingProgressUseCase
import com.retro99.reader.ui.media.PublicationSmilContentProvider
import com.retro99.reader.ui.media.smil.SmilQuickScanner
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.service.EpubPublicationService
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.MediaResource
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.usecase.SyncNowUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.resource.Resource
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HeadlessSessionFactoryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val books = mockk<ServerBooksRepository>()
    private val repositories = mockk<AuthenticatedRepositoryProvider> {
        coEvery { getBooksRepository(any()) } returns books
        coEvery { getReaderRepository(any()) } returns null
    }
    private val downloader = mockk<EbookFileDownloader> {
        every { getCachedEbookPath(BOOK_ID, BookType.READALOUD) } returns null
        coEvery { downloadEbook(any(), any(), any(), LOCAL_SERVER_ID) } throws
            IllegalStateException("No network client factory registered for server type: Local")
    }
    private val publications = mockk<EpubPublicationService>()
    private val preferences = mockk<Preferences>(relaxed = true)
    private val analytics = mockk<Analytics>(relaxed = true)
    private val smilParser = mockk<SmilParser>()
    private val saveProgress = mockk<SaveReadingProgressUseCase>()
    private val syncNow = mockk<SyncNowUseCase>()
    private val propagate = mockk<PropagateToLinkedCopiesUseCase>()

    init {
        coEvery { syncNow(any()) } returns SyncResult.NotConfigured
        coEvery { propagate(any(), any(), any()) } returns emptyList()
    }
    private val factory = HeadlessSessionFactory(
        publicationService = publications,
        repositoryProvider = repositories,
        ebookFileDownloader = downloader,
        saveProgressUseCase = saveProgress,
        propagateToLinkedCopiesUseCase = propagate,
        syncNowUseCase = syncNow,
        smilParser = smilParser,
        quickScanner = SmilQuickScanner(),
        clipRepository = mockk(relaxed = true),
        analytics = analytics,
        dataSourceFactory = mockk(relaxed = true),
        context = mockk(),
        preferences = preferences,
        userRegistry = mockk { every { getActiveProfileIdOrDefault() } returns "default" },
        installationDeviceIdentity = { SourceDeviceIdentity("this-phone") },
    )

    @Test fun `opens the imported read aloud file without a network client`() = runTest {
        val narrated = temporary.newFile("narrated.epub")
        val ebook = temporary.newFile("ebook.epub")
        assertOpens(book(LOCAL_SERVER_ID, resource(BookType.EBOOK, ebook), resource(BookType.READALOUD, narrated)), narrated, BookType.READALOUD)
        verify(exactly = 0) { downloader.getCachedEbookPath(any(), any()) }
        coVerify(exactly = 0) { downloader.downloadEbook(any(), any(), any(), any()) }
    }

    @Test fun `falls back from a stale read aloud path to the local EPUB ebook`() = runTest {
        val stale = File(temporary.root, "missing.epub")
        val ebook = temporary.newFile("legacy.epub")
        assertOpens(book(LOCAL_SERVER_ID, resource(BookType.READALOUD, stale), resource(BookType.EBOOK, ebook)), ebook, BookType.EBOOK)
        coVerify(exactly = 0) { downloader.downloadEbook(any(), any(), any(), any()) }
    }

    @Test fun `a local book with a missing read aloud and a PDF has no headless EPUB`() = runTest {
        val stale = File(temporary.root, "missing.epub")
        val pdf = temporary.newFile("book.pdf")
        val book = book(LOCAL_SERVER_ID, resource(BookType.READALOUD, stale), resource(BookType.EBOOK, pdf, "pdf"))
        every { books.getBook(BOOK_ID) } returns flowOf(Ok(book))
        assertNull(factory.createSession(LOCAL_SERVER_ID, BOOK_ID, mockk()))
        coVerify(exactly = 0) { publications.openPublication(any(), any(), any(), any()) }
        coVerify(exactly = 0) { downloader.downloadEbook(any(), any(), any(), any()) }
    }

    @Test fun `a remote book still uses its read aloud cache before downloading`() = runTest {
        val cached = temporary.newFile("cached.epub")
        every { downloader.getCachedEbookPath(BOOK_ID, BookType.READALOUD) } returns cached.path
        assertOpens(book(REMOTE_ID).copy(readaloudFilepath = "server-narrated.epub"), cached, BookType.READALOUD)
        coVerify(exactly = 0) { downloader.downloadEbook(any(), any(), any(), any()) }
    }

    @Test fun `a car opening a downloaded remote EPUB reads only its synced local checkpoint`() = runTest {
        val cached = temporary.newFile("remote-cache.epub")
        val item = book(REMOTE_ID).copy(readaloudFilepath = "server-narrated.epub")
        val positions = mockk<ServerReaderRepository> {
            coEvery { getPosition(BOOK_ID) } returns Ok(null)
            coEvery { getLocalPosition(BOOK_ID) } returns Ok(null)
        }
        coEvery { repositories.getReaderRepository(REMOTE_ID) } returns positions
        every { downloader.getCachedEbookPath(BOOK_ID, BookType.READALOUD) } returns cached.path
        every { books.getBook(BOOK_ID) } returns flowOf(Ok(item))
        coEvery { publications.openPublication(cached.path, REMOTE_ID, BOOK_ID, BookType.READALOUD) } returns
            Ok(EpubPublication(mockk(relaxed = true), REMOTE_ID, BOOK_ID, BookType.READALOUD))
        assertNotNull(factory.createSession(REMOTE_ID, BOOK_ID, mockk(relaxed = true), downloadedOnly = true))
        coVerify(exactly = 1) { positions.getLocalPosition(BOOK_ID) }
        coVerify(exactly = 0) { positions.getPosition(BOOK_ID) }
        every { downloader.getCachedEbookPath(BOOK_ID, BookType.READALOUD) } returns null
        assertNull(factory.createSession(REMOTE_ID, BOOK_ID, mockk(relaxed = true), downloadedOnly = true))
        coVerify(exactly = 0) { downloader.downloadEbook(any(), any(), any(), any()) }
    }

    @Test fun `an uncached remote book still downloads the same server path`() = runTest {
        val downloaded = temporary.newFile("downloaded.epub")
        val serverPath = "server-narrated.epub"
        coEvery { downloader.downloadEbook(serverPath, BOOK_ID, BookType.READALOUD, REMOTE_ID) } returns Ok(downloaded.path)
        assertOpens(book(REMOTE_ID).copy(readaloudFilepath = serverPath, ebookFilepath = "ebook.epub"), downloaded, BookType.READALOUD)
        coVerify(exactly = 1) { downloader.downloadEbook(serverPath, BOOK_ID, BookType.READALOUD, REMOTE_ID) }
    }

    @Test fun `a matching phone save opens Blue while stale or remote hints fall back to Amber`() = runTest {
        every { analytics.logException(any(), any<DiagnosticContext>()) } answers {
            throw AssertionError("Cannot prepare the test chapter", firstArg<Throwable>())
        }
        val narrated = temporary.newFile("multi-file.epub")
        val book = book(LOCAL_SERVER_ID, resource(BookType.READALOUD, narrated))
        val smil = "<smil><body><par><text src=\"chapter.xhtml#amber\"/></par></body></smil>"
        val resource = mockk<Resource> { coEvery { read() } returns Try.success(smil.encodeToByteArray()) }
        val publication = mockk<Publication>(relaxed = true) {
            every { baseUrl } returns null
            every { readingOrder } returns listOf(Link(href = checkNotNull(Url("chapter.xhtml"))))
            every { resources } returns listOf(Link(href = checkNotNull(Url("chapter.smil"))))
            every { get(checkNotNull(Url("chapter.smil"))) } returns resource
        }
        val content = PublicationSmilContentProvider(EpubPublication(publication, LOCAL_SERVER_ID, BOOK_ID, BookType.READALOUD), analytics)
        assertEquals(listOf("chapter.xhtml"), content.getReadingOrder())
        assertEquals(listOf("chapter.smil"), content.getAllSmilHrefs())
        assertEquals(smil, content.readSmilContent("chapter.smil"))
        every { smilParser.parseClips(smil) } returns listOf(
            SmilClip("chapter.xhtml#amber", "amber.m4a", 1.0, 7.0),
            SmilClip("chapter.xhtml#blue", "blue.m4a", 2.0, 8.0),
            SmilClip("chapter.xhtml#coral", "amber.m4a", 11.0, 17.0),
        )
        val save = narrationSave()
        val key = PreferencesKey.UserScoped("default", PreferencesKey.NarrationAudioFile(LOCAL_SERVER_ID, BOOK_ID).name)
        val originalHint = "chapter.xhtml\n500\nblue.m4a\n${save.observedAt}"
        var storedHint = originalHint
        var checkpoint: ServerPosition? = null
        every { preferences.getStringOrNull(key) } answers { storedHint }
        every { preferences.putString(key, any()) } answers { storedHint = secondArg() }
        coEvery { saveProgress(any()) } coAnswers {
            checkpoint = firstArg<PositionDomainModel>().toServerPosition().copy(sourceDeviceId = "this-phone")
            Ok(Unit)
        }
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            for ((position, initialTrack) in listOf(
                save to 1,
                save.copy(observedAt = "2026-11-26T12:00:01Z") to 0,
                save.copy(sourceDeviceId = "other-phone") to 0,
            )) {
                storedHint = originalHint
                setSavedPosition(position)
                val exoPlayer = mockk<ExoPlayer>(relaxed = true)
                val session = assertOpens(book, narrated, BookType.READALOUD, publication, exoPlayer)
                withContext(Dispatchers.Default) { session.play() }
                val mediaSources = slot<List<MediaSource>>()
                verify(exactly = 1) { exoPlayer.setMediaSources(capture(mediaSources), initialTrack, 500L) }
                if (initialTrack == 1) {
                    val listener = slot<Player.Listener>()
                    verify(exactly = 1) { exoPlayer.addListener(capture(listener)) }
                    every { exoPlayer.currentMediaItem } returns mediaSources.captured[initialTrack].mediaItem
                    every { exoPlayer.currentMediaItemIndex } returns initialTrack
                    every { exoPlayer.currentPosition } returns 500L
                    listener.captured.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    runCurrent()
                    verify(exactly = 1) { preferences.putString(key, match { "\n500\nblue.m4a\n" in it }) }

                    assertTrue(session.checkpointOnStop())
                    session.closeAndAwaitSave()
                    setSavedPosition(assertNotNull(checkpoint))
                    val replacementPlayer = mockk<ExoPlayer>(relaxed = true)
                    val replacement = assertOpens(book, narrated, BookType.READALOUD, publication, replacementPlayer)
                    withContext(Dispatchers.Default) { replacement.play() }
                    verify(exactly = 1) { replacementPlayer.setMediaSources(any(), 1, 500L) }
                    replacement.closeAndAwaitSave()
                } else {
                    session.closeAndAwaitSave()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
        verify(exactly = 0) { preferences.getStringOrNull(PreferencesKey.NarrationAudioFile(LOCAL_SERVER_ID, BOOK_ID)) }
    }

    @Test fun `a failed SMIL prepare followed by stop leaves the saved chapter clock intact`() = runTest {
        val file = temporary.newFile("empty-smil.epub")
        setSavedPosition(narrationSave())
        coEvery { saveProgress(any()) } returns Ok(Unit)
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val empty = mockk<Publication>(relaxed = true) {
                every { readingOrder } returns listOf(Link(href = checkNotNull(Url("chapter.xhtml"))))
                every { resources } returns emptyList()
            }
            val player = mockk<ExoPlayer>(relaxed = true)
            val session = assertOpens(book(LOCAL_SERVER_ID, resource(BookType.READALOUD, file)), file, BookType.READALOUD, empty, player)
            withContext(Dispatchers.Default) { session.play(startPlaying = false) }
            verify(exactly = 0) { player.setMediaSources(any(), any(), any()) }
            session.closeAndAwaitSave()
            coVerify(exactly = 0) { saveProgress(any()) }
            coVerify(exactly = 0) { syncNow(any()) }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun `a replacement waits for the previous session position to be saved`() = runTest {
        val narrated = temporary.newFile("previous.epub")
        setSavedPosition(narrationSave())
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        coEvery { saveProgress(any()) } coAnswers {
            started.complete(Unit)
            finish.await()
            Ok(Unit)
        }
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val book = book(LOCAL_SERVER_ID, resource(BookType.READALOUD, narrated))
            val session = assertOpens(book, narrated, BookType.READALOUD, singleChapterPublication())
            withContext(Dispatchers.Default) { session.play(startPlaying = false) }
            val replacement = async {
                session.closeAndAwaitSave()
                assertOpens(book, narrated, BookType.READALOUD)
            }
            try {
                runCurrent()
                assertTrue(started.isCompleted)
                assertFalse(replacement.isCompleted)
                coVerify(exactly = 1) { publications.openPublication(any(), LOCAL_SERVER_ID, BOOK_ID, BookType.READALOUD) }
            } finally {
                finish.complete(Unit)
            }
            replacement.await().closeAndAwaitSave()
            coVerify(exactly = 2) { publications.openPublication(any(), LOCAL_SERVER_ID, BOOK_ID, BookType.READALOUD) }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun `closing a paired car EPUB leaves an unrelated saved recording untouched`() = runTest {
        val narrated = temporary.newFile("edition.epub")
        val book = book(LOCAL_SERVER_ID, resource(BookType.READALOUD, narrated), resource(BookType.AUDIOBOOK, temporary.newFile("edition.m4b")))
        setSavedPosition(narrationSave().copy(locatorHref = "foreign.xhtml"))
        coEvery { saveProgress(any()) } returns Ok(Unit)
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val exo = mockk<ExoPlayer>(relaxed = true)
            val session = assertOpens(book, narrated, BookType.READALOUD, singleChapterPublication(), exo, pairedRecordings = true)
            withContext(Dispatchers.Default) { session.play(startPlaying = false) }
            verify(exactly = 1) { exo.setMediaSources(any(), 0, any()) }
            session.closeAndAwaitSave()
            coVerify(exactly = 0) { saveProgress(any()) }
            coVerify(exactly = 0) { propagate(any(), any(), any()) }
            coVerify(exactly = 0) { syncNow(any()) }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun singleChapterPublication(): Publication {
        val smil = "<smil><body><par><text src=\"chapter.xhtml#one\"/></par></body></smil>"
        val data = mockk<Resource> { coEvery { read() } returns Try.success(smil.encodeToByteArray()) }
        val publication = mockk<Publication>(relaxed = true) {
            every { baseUrl } returns null
            every { readingOrder } returns listOf(Link(href = checkNotNull(Url("chapter.xhtml"))))
            every { resources } returns listOf(Link(href = checkNotNull(Url("chapter.smil"))))
            every { get(checkNotNull(Url("chapter.smil"))) } returns data
        }
        every { smilParser.parseClips(smil) } returns listOf(SmilClip("chapter.xhtml#one", "one.m4a", 0.0, 7.0))
        return publication
    }

    private fun narrationSave() = ServerPosition(
        bookUuid = BOOK_ID, serverId = LOCAL_SERVER_ID, timestamp = 1L,
        createdAt = null, updatedAt = null, locatorHref = "chapter.xhtml",
        locatorType = "application/xhtml+xml", locatorTitle = null, locatorTarget = null,
        audioTimestampMs = 500L, chapterIndex = 0, progression = null, totalChapters = 1,
        totalDurationMs = null, totalProgression = null, position = null,
        observedAt = "2026-11-26T12:00:00Z", sourceDeviceId = "this-phone",
    )

    private fun setSavedPosition(save: ServerPosition) {
        val readerRepo = mockk<ServerReaderRepository> {
            coEvery { getPosition(BOOK_ID) } returns Ok(save)
        }
        coEvery { repositories.getReaderRepository(LOCAL_SERVER_ID) } returns readerRepo
    }

    private suspend fun assertOpens(
        book: ServerBook,
        file: File,
        type: BookType,
        publication: Publication = mockk(relaxed = true),
        exoPlayer: ExoPlayer = mockk(relaxed = true),
        pairedRecordings: Boolean = false,
    ): HeadlessPlaybackSession {
        every { books.getBook(BOOK_ID) } returns flowOf(Ok(book))
        val epub = EpubPublication(publication, book.serverId, BOOK_ID, type)
        coEvery { publications.openPublication(file.path, book.serverId, BOOK_ID, type) } returns Ok(epub)
        return assertNotNull(factory.createSession(book.serverId, BOOK_ID, exoPlayer, pairedRecordings)).also {
            coVerify(atLeast = 1) { publications.openPublication(file.path, book.serverId, BOOK_ID, type) }
        }
    }

    private fun book(serverId: String, vararg files: MediaResource) = ServerBook(
        uuid = BOOK_ID, serverId = serverId, title = "Narration fixture", description = null,
        coverUrl = null, authors = emptyList(), narrators = emptyList(), series = emptyList(), tags = emptyList(),
        hasEbook = files.any { it.mediaType == BookType.EBOOK.value }, hasAudiobook = false, hasReadaloud = true,
        isLocal = serverId == LOCAL_SERVER_ID, mediaResources = files.toList(),
    )

    private fun resource(type: BookType, file: File, kind: String? = null) = MediaResource(type.value, file.path, kind = kind)

    private companion object {
        const val BOOK_ID = "fixture-book"
        const val REMOTE_ID = "fixture-server"
    }
}
