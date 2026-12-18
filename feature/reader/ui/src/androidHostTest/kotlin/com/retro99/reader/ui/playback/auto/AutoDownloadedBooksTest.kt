package com.retro99.reader.ui.playback.auto

import com.retro99.reader.domain.usecase.DownloadedAudioLibrary
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import androidx.media3.common.MediaItem
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.SettableFuture
import com.retro99.reader.ui.playback.TtsSessionPlayer
import com.retro99.reader.ui.playback.newPlaybackPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import com.retro99.reader.ui.playback.MediaPlaybackService
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.BookDownloadManager
import kotlinx.coroutines.flow.Flow
import com.retro99.reader.domain.usecase.ObserveDownloadedAudioBooksUseCase
import com.retro99.reader.domain.usecase.DownloadedAudioBook
import com.retro99.server.api.MediaResource
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import com.retro99.reader.domain.model.DownloadKey
import com.retro99.reader.domain.model.DownloadState
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.After
import org.junit.Test
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.test.TestScope
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoDownloadedBooksTest {
    @Before fun mainDispatcher() = Dispatchers.setMain(Dispatchers.Unconfined)
    @After fun resetDispatcher() = Dispatchers.resetMain()

    @Test fun `car shelf lists a downloaded audiobook and narrated EPUB but excludes a cloud only book and text`() = runTest {
        val audio = book("Audio", BookType.AUDIOBOOK, "/tracks")
        val narrated = book("Narrated", BookType.READALOUD, "/narrated.epub")
        val cloud = book("Cloud only", BookType.AUDIOBOOK, null)
        val text = book("Text", BookType.EBOOK, "/text.epub")
        val books = mockk<GetBooksUseCase>()
        every { books.observeCopiesAsSourcesLoad() } returns flowOf(
            GetBooksUseCase.SourcesLoad(emptyList(), allAnswered = false),
            GetBooksUseCase.SourcesLoad(listOf(audio, narrated, cloud, text), allAnswered = false, localAnswered = true),
        )
        val browser = AutoMediaBrowser(ObserveDownloadedAudioBooksUseCase(books, mockk<ReaderSettingsRepository>(), downloads()), backgroundScope)
        assertEquals(AutoMediaIds.BOOKS, browser.getChildren(AutoMediaIds.ROOT)!!.first().mediaId)
        val items = browser.getChildren(AutoMediaIds.BOOKS).orEmpty()
        assertEquals(listOf("Audio", "Narrated"), items.map { it.mediaMetadata.title.toString() })
        assertTrue(items.all { it.mediaMetadata.isPlayable == true })
        assertEquals(AutoMediaIds.bookId("local", "Narrated"), items.last().mediaId)
    }

    @Test fun `Media3 subscriptions can resolve the downloaded books folder`() = runTest {
        val browser = browser()
        val result = callback(browser).onGetItem(mockk(), mockk(), AutoMediaIds.BOOKS).await()
        assertEquals(LibraryResult.RESULT_SUCCESS, result.resultCode)
        assertEquals(true, result.value?.mediaMetadata?.isBrowsable)
    }

    @Test fun `selecting a car book gives Media3 the item to prepare`() = runTest {
        val browser = browser(DownloadedAudioBook(book("Narrated", BookType.READALOUD, "/book.epub"), BookType.READALOUD))
        val id = AutoMediaIds.bookId("local", "Narrated")
        val item = MediaItem.Builder().setMediaId(id).setUri("https://example.invalid/untrusted.mp3").build()
        val result = callback(browser).onSetMediaItems(mockk(), mockk(), mutableListOf(item), 0, 0).await()
        assertEquals(listOf(id), result.mediaItems.map { it.mediaId })
        assertEquals(null, result.mediaItems.single().localConfiguration)
    }

    @Test fun `a car request beyond the last browse page succeeds with no items`() = runTest {
        val result = callback(browser()).onGetChildren(mockk(), mockk(), AutoMediaIds.ROOT, Int.MAX_VALUE, Int.MAX_VALUE, null).await()
        assertEquals(LibraryResult.RESULT_SUCCESS, result.resultCode)
        assertTrue(result.value!!.isEmpty())
    }

    @Test fun `prepare alone is silent and pause reaches the player while a car book is opening`() {
        val raw = newPlaybackPlayer(ApplicationProvider.getApplicationContext<Context>())
        val loading = SettableFuture.create<Unit>()
        var selected: String? = null
        try {
            val session = TtsSessionPlayer(raw, { null }, {}, setCarItem = { item ->
                selected = item.mediaId
                loading
            })
            val id = AutoMediaIds.bookId("local", "Audio", BookType.AUDIOBOOK)
            session.setMediaItem(MediaItem.Builder().setMediaId(id).build())
            session.prepare()
            assertEquals(id, selected)
            assertEquals(false, raw.playWhenReady)
            session.play()
            assertEquals(true, raw.playWhenReady)
            session.pause()
            loading.set(Unit)
            assertEquals(false, raw.playWhenReady)
        } finally {
            raw.release()
        }
    }

    @Test fun `a local book cover is available to the car without embedding its bytes`() = runTest {
        val audio = book("Audio", BookType.AUDIOBOOK, "/tracks").copy(coverUrl = "file:///imported_covers/cover.jpg")
        val observeBooks = mockk<ObserveDownloadedAudioBooksUseCase> {
            every { this@mockk() } returns flowOf(DownloadedAudioLibrary(listOf(DownloadedAudioBook(audio, BookType.AUDIOBOOK)), true))
        }
        val cover = CompletableDeferred<Uri>()
        val browser = AutoMediaBrowser(observeBooks, backgroundScope, coverArt = { cover.await() })
        val playable = browser.getChildren(AutoMediaIds.BOOKS)!!.single()
        assertEquals(true, playable.mediaMetadata.isPlayable)
        assertEquals(null, playable.mediaMetadata.artworkUri)
        cover.complete(Uri.parse("content://parrot.fileprovider/cover"))
        runCurrent()
        val row = browser.getChildren(AutoMediaIds.BOOKS)!!.single()
        assertEquals("content", row.mediaMetadata.artworkUri?.scheme)
        assertEquals(null, row.mediaMetadata.artworkData)
    }

    @Test fun `car search notifies the controller and pages matching titles including zero matches`() = runTest {
        val audio = DownloadedAudioBook(book("Parrot Audio", BookType.AUDIOBOOK, "/tracks"), BookType.AUDIOBOOK)
        val session = mockk<MediaLibrarySession>(relaxed = true)
        val host = mockk<androidx.media3.session.MediaSession.ControllerInfo>()
        val callbacks = callback(browser(audio))
        assertEquals(LibraryResult.RESULT_SUCCESS, callbacks.onSearch(session, host, "PARROT", null).await().resultCode)
        verify { session.notifySearchResultChanged(host, "PARROT", 1, null) }
        assertEquals(listOf("Parrot Audio"), callbacks.onGetSearchResult(session, host, "PARROT", 0, 1, null).await().value!!.map { it.mediaMetadata.title })
        assertTrue(callbacks.onGetSearchResult(session, host, "PARROT", 1, 1, null).await().value!!.isEmpty())
        assertEquals(LibraryResult.RESULT_SUCCESS, callbacks.onSearch(session, host, "missing", null).await().resultCode)
        verify { session.notifySearchResultChanged(host, "missing", 0, null) }
        assertTrue(callbacks.onGetSearchResult(session, host, "missing", 0, 1, null).await().value!!.isEmpty())
    }

    @Test fun `a car play from search resolves the title and refuses an unknown title`() = runTest {
        val id = AutoMediaIds.bookId("local", "Parrot Audio", BookType.AUDIOBOOK)
        val book = DownloadedAudioBook(book("Parrot Audio", BookType.AUDIOBOOK, "/tracks"), BookType.AUDIOBOOK)
        val callbacks = callback(browser(book))
        fun request(query: String) = MediaItem.Builder()
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(query).build()).build()
        val found = callbacks.onSetMediaItems(mockk(), mockk(), listOf(request("Parrot Audio")), 0, 0).await()
        assertEquals(id, found.mediaItems.single().mediaId)
        assertFailsWith<IllegalArgumentException> {
            callbacks.onSetMediaItems(mockk(), mockk(), listOf(request("An absent title")), 0, 0).await()
        }
    }

    @Test fun `different recordings for the same title can each be selected and the same source appears once`() = runTest {
        val both = book("Both", BookType.READALOUD, "/shelf/narrated.epub").copy(
            mediaResources = listOf(MediaResource("readaloud", "/shelf/narrated.epub"), MediaResource("audiobook", "/shelf/tracks")),
        )
        val shared = both.copy(uuid = "Shared", title = "Shared", mediaResources = listOf(
            MediaResource("readaloud", "/shelf/shared.epub"), MediaResource("audiobook", "/shelf/shared.epub"),
        ))
        val books = mockk<GetBooksUseCase> {
            every { observeCopiesAsSourcesLoad() } returns flowOf(GetBooksUseCase.SourcesLoad(listOf(shared, both), true))
        }
        val browser = AutoMediaBrowser(ObserveDownloadedAudioBooksUseCase(books, mockk(), downloads()), backgroundScope)
        val rows = browser.getChildren(AutoMediaIds.BOOKS)!!
        assertEquals(listOf("EPUB Listening · Both", "Audiobook · Both", "Shared"), rows.map { it.mediaMetadata.title })
        assertEquals(listOf("book:local:Both", "audiobook:local:Both", "book:local:Shared"), rows.map { it.mediaId })
        assertEquals(listOf("Author", "Author"), rows.take(2).map { it.mediaMetadata.subtitle })
    }

    @Test fun `finishing a server download while the car is connected refreshes the shelf`() = runTest {
        val audio = mockk<BookDomainModel.StorytellerBook>(relaxed = true) {
            every { uuid } returns "server-book"
            every { serverId } returns "server"
            every { title } returns "Remote audiobook"
            every { authors } returns emptyList()
            every { coverUrl } returns null
            every { readaloud } returns null
            every { ebook } returns null
            every { audiobook } returns mockk(relaxed = true)
        }
        val books = mockk<GetBooksUseCase> {
            every { observeCopiesAsSourcesLoad() } returns flowOf(GetBooksUseCase.SourcesLoad(listOf(audio), true))
        }
        val states = MutableStateFlow<Map<DownloadKey, DownloadState>>(emptyMap())
        val key = DownloadKey("server-book", BookType.AUDIOBOOK)
        val settings = mockk<ReaderSettingsRepository> {
            coEvery { getCachedMediaPath(key.bookUuid, key.bookType) } answers { "/tracks".takeIf { states.value[key] == DownloadState.Cached } }
        }
        val browser = AutoMediaBrowser(ObserveDownloadedAudioBooksUseCase(books, settings, downloads(states)), backgroundScope)
        assertTrue(browser.getChildren(AutoMediaIds.BOOKS)!!.isEmpty())
        states.value = mapOf(key to DownloadState.Cached)
        runCurrent()
        assertEquals("Remote audiobook", browser.getChildren(AutoMediaIds.BOOKS)!!.singleOrNull()?.mediaMetadata?.title)
    }

    @Test fun `car offers eligible text with a reading voice and keeps embedded narration and native audio distinct`() = runTest {
        val text = book("Text", BookType.EBOOK, "/text.epub")
        val audio = book("Both", BookType.AUDIOBOOK, "/audio.m4b")
        val both = audio.copy(mediaResources = audio.mediaResources + MediaResource(BookType.EBOOK.value, "/both.epub"))
        val embedded = book("Narrated", BookType.READALOUD, "/narrated.epub").let {
            it.copy(mediaResources = it.mediaResources + MediaResource(BookType.EBOOK.value, "/same.epub"))
        }
        val unsupported = book("Unvoiced", BookType.EBOOK, "/unvoiced.epub")
        val books = mockk<GetBooksUseCase> {
            every { observeCopiesAsSourcesLoad() } returns flowOf(GetBooksUseCase.SourcesLoad(listOf(text, both, embedded, unsupported), true))
        }
        val browser = AutoMediaBrowser(ObserveDownloadedAudioBooksUseCase(books, mockk(), downloads()), backgroundScope,
            canReadAloud = { _, id -> id != "Unvoiced" })
        browser.getChildren(AutoMediaIds.ROOT)
        runCurrent()
        val rows = browser.getChildren(AutoMediaIds.BOOKS)!!
        assertEquals(listOf("tts:local:Both", "audiobook:local:Both", "book:local:Narrated", "tts:local:Text"), rows.map { it.mediaId })
        assertEquals(listOf("EPUB Listening · Both", "Audiobook · Both", "Narrated", "Text"), rows.map { it.mediaMetadata.title })
        assertTrue(rows[1].mediaMetadata.extras?.getBoolean(AutoMediaIds.PAIRED_RECORDINGS) != true,
            "The native book is the only physical recording in a text and audiobook pair")
        assertEquals("Reading voice · Author", rows.first().mediaMetadata.subtitle)
        assertEquals("Reading voice · Author", rows.last().mediaMetadata.subtitle)
        assertEquals("tts:local:Text", browser.search("Text").single().mediaId)
        assertEquals(null, browser.getItem("tts:local:Unvoiced"))
    }

    @Test fun `a playable text edition and its native pair appear before a slower text is checked`() = runTest {
        val audio = book("Alpha", BookType.AUDIOBOOK, "/alpha.m4b")
        val both = audio.copy(mediaResources = audio.mediaResources + MediaResource(BookType.EBOOK.value, "/alpha.epub"))
        val slow = book("Zulu", BookType.EBOOK, "/zulu.epub")
        val books = mockk<GetBooksUseCase> {
            every { observeCopiesAsSourcesLoad() } returns flowOf(GetBooksUseCase.SourcesLoad(listOf(slow, both), true))
        }
        val checked = CompletableDeferred<Boolean>()
        val browser = AutoMediaBrowser(ObserveDownloadedAudioBooksUseCase(books, mockk(), downloads()), backgroundScope,
            canReadAloud = { _, id -> if (id == "Zulu") checked.await() else true })
        browser.getChildren(AutoMediaIds.ROOT)
        runCurrent()
        assertEquals(listOf("EPUB Listening · Alpha", "Audiobook · Alpha"),
            browser.getChildren(AutoMediaIds.BOOKS)!!.map { it.mediaMetadata.title })
        assertEquals("tts:local:Alpha", browser.getItem("tts:local:Alpha")?.mediaId)
        checked.complete(true)
        runCurrent()
        assertEquals("Zulu", browser.getChildren(AutoMediaIds.BOOKS)!!.last().mediaMetadata.title)
    }

    @Test fun `car voice selects an exact pending text title ahead of a recorded substring and refreshes the open search`() = runTest {
        val audio = book("Alice in Wonderland", BookType.AUDIOBOOK, "/alice.m4b")
        val text = book("Alice", BookType.EBOOK, "/alice.epub")
        val books = mockk<GetBooksUseCase> {
            every { observeCopiesAsSourcesLoad() } returns flowOf(GetBooksUseCase.SourcesLoad(listOf(audio, text), true))
        }
        val checked = CompletableDeferred<Boolean>()
        val browser = AutoMediaBrowser(ObserveDownloadedAudioBooksUseCase(books, mockk(), downloads()), backgroundScope,
            canReadAloud = { _, _ -> checked.await() })
        val session = mockk<MediaLibrarySession>(relaxed = true)
        val host = mockk<androidx.media3.session.MediaSession.ControllerInfo>(relaxed = true)
        val callback = callback(browser)
        callback.onSearch(session, host, "Alice", null).await()
        verify { session.notifySearchResultChanged(host, "Alice", 1, null) }
        val selection = MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("Alice").build()).build()
        val playing = async { callback.onSetMediaItems(session, host, mutableListOf(selection), 0, 0).await() }
        runCurrent()
        checked.complete(true)
        assertEquals("tts:local:Alice", playing.await().mediaItems.single().mediaId)
        runCurrent()
        verify { session.notifySearchResultChanged(host, "Alice", 2, null) }
        callback.onDisconnected(session, host)
    }

    @Test fun `cold speech search and item resolution wait for local voice validation while recorded browse is available`() = runTest {
        val audio = book("Recording", BookType.AUDIOBOOK, "/fixture.m4b")
        val text = book("Spoken text", BookType.EBOOK, "/text.epub")
        val books = mockk<GetBooksUseCase> {
            every { observeCopiesAsSourcesLoad() } returns flowOf(GetBooksUseCase.SourcesLoad(listOf(audio, text), true))
        }
        val checked = CompletableDeferred<Boolean>()
        val browser = AutoMediaBrowser(ObserveDownloadedAudioBooksUseCase(books, mockk(), downloads()), backgroundScope,
            canReadAloud = { _, _ -> checked.await() })
        assertEquals("Recording", browser.getChildren(AutoMediaIds.BOOKS)!!.single().mediaMetadata.title)
        val query = async { browser.search("Spoken text") }
        val item = async { browser.getItem("tts:local:Spoken text") }
        runCurrent()
        checked.complete(true)
        assertEquals("tts:local:Spoken text", item.await()?.mediaId)
        assertEquals("tts:local:Spoken text", query.await().singleOrNull()?.mediaId)
    }

    @Test fun `a stale car reading voice selection sends the parked setup error to the requesting controller`() = runTest {
        val session = mockk<MediaLibrarySession>(relaxed = true)
        val controller = mockk<androidx.media3.session.MediaSession.ControllerInfo>()
        val item = MediaItem.Builder().setMediaId("tts:local:unavailable").build()
        assertFailsWith<IllegalStateException> {
            callback(browser()).onSetMediaItems(session, controller, mutableListOf(item), 0, 0).await()
        }
        verify { session.sendError(controller, match { it.code == androidx.media3.session.SessionError.ERROR_SESSION_SETUP_REQUIRED &&
            it.message == "No offline reading voice is available for this book. Set up a voice in Parrot when parked." }) }
    }

    @Test fun `a remembered server book waits for its source while local browse answers immediately`() = runTest {
        val remote = book("Remote", BookType.AUDIOBOOK, "/tracks").copy(serverId = "server")
        val sources = MutableStateFlow(GetBooksUseCase.SourcesLoad(emptyList(), allAnswered = false, localAnswered = true))
        val books = mockk<GetBooksUseCase> { every { observeCopiesAsSourcesLoad() } returns sources }
        val browser = AutoMediaBrowser(ObserveDownloadedAudioBooksUseCase(books, mockk(), downloads()), backgroundScope)
        assertTrue(browser.getChildren(AutoMediaIds.BOOKS)!!.isEmpty())
        val id = AutoMediaIds.bookId("server", remote.uuid, BookType.AUDIOBOOK)
        val requested = async { browser.getItem(id) }
        runCurrent()
        sources.value = GetBooksUseCase.SourcesLoad(listOf(remote), allAnswered = true, localAnswered = true)
        assertEquals(id, requested.await()?.mediaId)
        assertEquals(null, browser.getItem(AutoMediaIds.bookId("server", "removed", BookType.AUDIOBOOK)))
    }

    @Test fun `a car hardware Play after service recreation resolves the last offline selection`() = runTest {
        val audio = DownloadedAudioBook(book("Car book", BookType.AUDIOBOOK, "/tracks"), BookType.AUDIOBOOK)
        val browser = browser(audio)
        val session = mockk<MediaLibrarySession>(relaxed = true) {
            every { isAutoCompanionController(any()) } returns true
        }
        val controller = mockk<androidx.media3.session.MediaSession.ControllerInfo>(relaxed = true)
        val id = AutoMediaIds.bookId("local", "Car book", BookType.AUDIOBOOK)
        val restored = MediaPlaybackService().LibraryCallback(browser) { id }
            .onPlaybackResumption(session, controller, true).await()
        assertEquals(listOf(id), restored.mediaItems.map { it.mediaId })
        val metadata = MediaPlaybackService().LibraryCallback(browser) { id }
            .onPlaybackResumption(session, controller, false).await()
        assertEquals(listOf(id), metadata.mediaItems.map { it.mediaId })
        for (missing in listOf(null, "audiobook:local:removed")) {
            assertFailsWith<UnsupportedOperationException> {
                MediaPlaybackService().LibraryCallback(browser) { missing }.onPlaybackResumption(session, controller, true).await()
            }
        }
        val phone = mockk<MediaLibrarySession>(relaxed = true)
        assertFailsWith<UnsupportedOperationException> {
            MediaPlaybackService().LibraryCallback(browser) { id }.onPlaybackResumption(phone, controller, true).await()
        }
    }

    private fun downloads(states: Flow<Map<DownloadKey, DownloadState>> = flowOf(emptyMap())): BookDownloadManager =
        mockk { every { observeAllDownloads() } returns states }

    private fun TestScope.browser(vararg books: DownloadedAudioBook): AutoMediaBrowser {
        val observeBooks = mockk<ObserveDownloadedAudioBooksUseCase> { every { this@mockk() } returns flowOf(DownloadedAudioLibrary(books.toList(), true)) }
        return AutoMediaBrowser(observeBooks, backgroundScope)
    }

    private fun callback(browser: AutoMediaBrowser): MediaLibrarySession.Callback = MediaPlaybackService().LibraryCallback(browser)

    private fun book(title: String, type: BookType, path: String?) = BookDomainModel.LibraryBook(
        uuid = title, serverId = "local", serverType = null, title = title, description = null,
        coverUrl = null, author = "Author", publicationDate = null, addedAt = "", lastOpenedAt = null,
        mediaResources = listOf(MediaResource(type.value, path)),
    )
}
