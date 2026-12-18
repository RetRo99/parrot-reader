package com.retro99.home.ui.navigation

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.toMutableStateList
import com.retro99.analytics.api.ContinueReadingEntryPoint
import com.github.michaelbull.result.Ok
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.server.api.MediaResource
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.books.domain.DeviceLibraryRepository
import com.retro99.books.domain.copy.LibraryCopyFiles
import com.retro99.catalogue.domain.CatalogueAcquisitionManager
import com.retro99.catalogue.domain.CatalogueAddition
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import com.retro99.home.ui.deeplink.DeepLinkHandler
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.usecase.ClearCurrentlyReadingUseCase
import com.retro99.reader.domain.usecase.GetCurrentlyReadingUseCase
import com.retro99.base.server.LOCAL_SERVER_ID
import io.mockk.coEvery
import io.mockk.verify
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.playback.NowPlayingProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Round 10, items 2 and 3. The real [HomeNavigationViewModel], built on relaxed collaborators, through its real init: round 9's first fix
 * declared the rule after `init`, so observeNowPlaying() read it before it existed and Home crashed on launch (NPE). The pure rule's
 * tests could not see that order.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeNavigationViewModelInitTest {
    private val info = MutableStateFlow<NowPlayingInfo?>(null)
    private val playing = MutableStateFlow(false)
    private val book = NowPlayingInfo(serverId = "s", bookUuid = "b1", bookType = BookType.EBOOK, bookTitle = "Book", coverUrl = null)

    private val dispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun home(
        getCurrentlyReading: GetCurrentlyReadingUseCase = mockk(relaxed = true),
        clearCurrentlyReading: ClearCurrentlyReadingUseCase = mockk(relaxed = true),
        preferences: Preferences = mockk(relaxed = true),
        deviceLibrary: DeviceLibraryRepository = mockk(relaxed = true),
        libraryFiles: LibraryCopyFiles = mockk(relaxed = true),
        getBook: GetBookByUuidUseCase = mockk(relaxed = true),
        registry: UserRegistry = mockk(relaxed = true),
        acquisitions: CatalogueAcquisitionManager = mockk { every { additions } returns emptyFlow() },
    ): HomeNavigationViewModel {
        val provider = mockk<NowPlayingProvider>(relaxed = true)
        every { provider.nowPlayingInfo } returns info
        every { provider.isPlaying } returns playing
        every { provider.playbackOwner } returns null
        return HomeNavigationViewModel(
            deepLinkHandler = DeepLinkHandler(),
            analytics = mockk(relaxed = true),
            getCurrentlyReadingUseCase = getCurrentlyReading,
            observeCurrentlyReadingUseCase = mockk(relaxed = true),
            clearCurrentlyReadingUseCase = clearCurrentlyReading,
            preferences = preferences,
            userRegistry = registry,
            getUserPreferenceUseCase = mockk(relaxed = true),
            observeUserPreferenceUseCase = mockk(relaxed = true),
            saveUserPreferenceUseCase = mockk(relaxed = true),
            nowPlayingProvider = provider,
            prepareEbookUseCase = mockk(relaxed = true),
            getBookByUuidUseCase = getBook,
            observeCloudAuthState = mockk(relaxed = true),
            deviceLibrary = deviceLibrary,
            libraryFiles = libraryFiles,
            acquisitionManager = acquisitions,
            listenReading = mockk(relaxed = true),
        )
    }

    @Test
    fun onlyFreshAdditionsInTheActiveProfileSurviveUntilSeenOrDismissed() {
        val profiles = MutableStateFlow(UserProfile("one", "First", createdAt = 0))
        val registry = mockk<UserRegistry>(relaxed = true) {
            every { observeActiveProfile() } returns profiles
            every { getActiveProfileIdOrDefault() } answers { profiles.value.id }
        }
        val events = MutableSharedFlow<CatalogueAddition>(extraBufferCapacity = 8)
        val acquisitions = mockk<CatalogueAcquisitionManager> { every { additions } returns events }
        val a = CatalogueAddition("one", "a", "Emma", "Wikisource")
        val b = a.copy(libraryBookId = "b", title = "Persuasion")
        val elsewhere = b.copy(profileId = "two")
        events.tryEmit(a)
        val home = home(registry = registry, acquisitions = acquisitions)
        assertTrue(home.catalogueAdditions.value.isEmpty())
        listOf(elsewhere, a, b, a).forEach { assertTrue(events.tryEmit(it)) }
        assertEquals(listOf(a, b), home.catalogueAdditions.value)
        home.editionsSeen(listOf("a"))
        assertEquals(listOf(b), home.catalogueAdditions.value)
        profiles.value = UserProfile("two", "Second", createdAt = 0)
        assertTrue(home.catalogueAdditions.value.isEmpty())
        listOf(a, elsewhere).forEach { assertTrue(events.tryEmit(it)) }
        assertEquals(listOf(elsewhere), home.catalogueAdditions.value)
        home.editionsSeen(listOf("b"))
        assertTrue(home.catalogueAdditions.value.isEmpty())
    }

    // Round 10, item 2: the first look at the flow is "nothing plays" (null), and a real start follows: that is a start, and it opens
    // the reader. The flow is a StateFlow all the way down (MediaPlaybackController._nowPlayingBook, kept by an eager stateIn on
    // Dispatchers.Main.immediate), so its first value is the current one, not a placeholder: a book that already plays arrives as
    // the first look and is never a start (the rule's first test); a null first look means nothing played at that moment.
    @Test
    fun `a first look at nothing and a start that follows opens the reader`() {
        val home = home()
        assertEquals(null, home.viewState.value.nowPlayingInfo)
        info.value = book
        assertEquals(book, home.viewState.value.nowPlayingInfo)
        val event = home.navigationEvents.replayCache.single()
        assertTrue(event is HomeNavigationEvent.NavigateToReaderReplacing, "a book that starts after Home is up opens its reader: $event")
    }

    @Test
    fun `a setup book whose type never arrives still opens in the ebook reader`() = runTest(dispatcher) {
        val getBook = mockk<GetBookByUuidUseCase>()
        every { getBook(LOCAL_SERVER_ID, "frankenstein") } returns flow { awaitCancellation() }
        val home = home(getBook = getBook)
        backgroundScope.launch(dispatcher) { home.openSetupBook("frankenstein") }
        assertTrue(home.navigationEvents.replayCache.isEmpty())

        dispatcher.scheduler.advanceTimeBy(5_001)
        val event = assertIs<HomeNavigationEvent.NavigateTo>(home.navigationEvents.replayCache.singleOrNull())
        assertEquals(HomeDestination.Reader(LOCAL_SERVER_ID, "frankenstein", BookType.EBOOK), event.destination)
    }

    @Test
    fun `Downloads waits for a slow audiobook lookup and opens the player`() {
        val audio = mockk<BookDomainModel.LibraryBook>()
        every { audio.mediaResources } returns listOf(MediaResource("audiobook", localPath = "/books/test.m4b"))
        val getBook = mockk<GetBookByUuidUseCase>()
        every { getBook(LOCAL_SERVER_ID, "audio") } returns flow {
            delay(6_000)
            emit(Ok(audio))
        }
        val home = home(getBook = getBook)
        home.onIntent(HomeNavigationIntent.RequestOpenLibraryBook("audio"))
        dispatcher.scheduler.advanceTimeBy(6_001)

        val event = assertIs<HomeNavigationEvent.NavigateTo>(home.navigationEvents.replayCache.single())
        assertEquals(BookType.AUDIOBOOK, assertIs<HomeDestination.Reader>(event.destination).bookType)
    }

    private fun openAudiobook(
        home: HomeNavigationViewModel,
        entryPoint: String? = ContinueReadingEntryPoint.Shelf.value,
        listenMode: Boolean = false,
    ): HomeNavigationEvent.NavigateTo {
        home.onIntent(
            HomeNavigationIntent.RequestOpenReader(
                serverId = "s",
                bookUuid = "audiobook",
                bookType = BookType.AUDIOBOOK,
                bookTitle = "Audiobook",
                continueReadingEntryPoint = entryPoint,
                listenMode = listenMode,
            ),
        )
        return assertIs<HomeNavigationEvent.NavigateTo>(home.navigationEvents.replayCache.single())
    }

    @Test
    fun `deliberate audiobook opens arm the visible player once`() {
        for ((entryPoint, listenMode) in listOf(
            ContinueReadingEntryPoint.Shelf.value to false,
            ContinueReadingEntryPoint.FloatingBubble.value to false,
            null to false, // Book details
            null to true, // Listening stopped snackbar
        )) {
            val home = home()
            val event = openAudiobook(home, entryPoint, listenMode)
            val destination = assertIs<HomeDestination.Reader>(event.destination)
            assertTrue(destination.isReaderFor("s", "audiobook", BookType.AUDIOBOOK))
            assertTrue(destination.opensAudiobookPlayer())
            assertTrue(event.userInitiated)
            assertNull(home.listenRequest.value)
            assertFalse(home.consumeAudiobookStart(destination))
            home.onNavigationApplied(event, destination)
            assertTrue(home.consumeAudiobookStart(destination))
            assertFalse(home.consumeAudiobookStart(destination))
        }
    }

    @Test
    fun `a replacement playback session stays on the current tab while the mini player is expanded`() {
        val home = home()
        info.value = book
        home.clearNavigationEventReplayCache()

        home.miniPlayerExpanded = true
        val replacement = book.copy(bookUuid = "b2", bookTitle = "Replacement")
        info.value = replacement

        assertEquals(replacement, home.viewState.value.nowPlayingInfo)
        assertTrue(home.navigationEvents.replayCache.isEmpty())

        home.miniPlayerExpanded = false
        info.value = book.copy(bookUuid = "b3")
        assertIs<HomeNavigationEvent.NavigateToReaderReplacing>(home.navigationEvents.replayCache.single())
    }

    @Test
    fun `mini-player open preserves playback but Try again arms the same route`() {
        val home = home()
        val audiobook = book.copy(bookUuid = "audiobook", bookType = BookType.AUDIOBOOK)
        val destination = assertNotNull(miniPlayerDestination(audiobook))
        for (retry in listOf(false, true)) {
            home.onIntent(HomeNavigationIntent.NavigateTo(destination, startAudiobook = retry))
            val event = assertIs<HomeNavigationEvent.NavigateTo>(home.navigationEvents.replayCache.single())
            home.onNavigationApplied(event, destination)
            assertEquals(retry, home.consumeAudiobookStart(destination))
            assertFalse(home.consumeAudiobookStart(destination))
        }
    }

    @Test
    fun `the saved audiobook route keeps the book without replaying the original Listen`() {
        val retainedHome = home()
        val event = openAudiobook(retainedHome)
        val opened = assertIs<HomeDestination.Reader>(event.destination)
        retainedHome.onNavigationApplied(event, opened)
        retainedHome.clearNavigationEventReplayCache()
        val details = HomeDestination.BookDetail(opened.serverId, opened.bookUuid)
        val stack = listOf(HomeDestination.BooksList, details, opened).toMutableStateList()
        val saved = assertNotNull(with(HomeDestinationListSaver) { SaverScope { true }.save(stack) })
        assertFalse(saved.contains("startAudiobook"))
        val legacy = saved.dropLast(2) + ""","startAudiobook":true}]"""

        for (encodedStack in listOf(saved, legacy)) {
            val restored = assertNotNull(HomeDestinationListSaver.restore(encodedStack))
            assertEquals(stack.toList(), restored.toList())
            val reader = assertIs<HomeDestination.Reader>(restored.last())
            assertFalse(home().consumeAudiobookStart(reader))
        }

        // Activity recreation keeps the same entry identity and navigation ViewModel.
        val rotated = assertIs<HomeDestination.Reader>(HomeDestinationListSaver.restore(saved)?.last())
        assertTrue(retainedHome.consumeAudiobookStart(rotated))
        assertFalse(retainedHome.consumeAudiobookStart(rotated))
    }

    @Test
    fun `a book that already plays when Home is built does not open its reader`() {
        info.value = book
        val home = home()
        assertEquals(book, home.viewState.value.nowPlayingInfo)
        assertEquals(emptyList(), home.navigationEvents.replayCache)
    }

    // QA-BUG-0526: the launch path only decides where to go; it never clears "Continue reading".
    private fun launch(
        serverId: String,
        ids: kotlinx.coroutines.flow.Flow<Set<String>>,
        localFile: String? = "/library/last.epub",
        inCloud: Boolean = false,
    ): Pair<HomeNavigationViewModel, ClearCurrentlyReadingUseCase> {
        val reading = CurrentlyReadingDomainModel(serverId, "last", BookType.EBOOK, "Last", null, 0.4)
        val get = mockk<GetCurrentlyReadingUseCase>(relaxed = true).also { every { it.invoke() } returns reading }
        val clear = mockk<ClearCurrentlyReadingUseCase>(relaxed = true)
        val prefs = mockk<Preferences>(relaxed = true).also { every { it.getBoolean(PreferencesKey.OpenLastBookOnLaunch, any()) } returns true }
        val library = mockk<DeviceLibraryRepository>(relaxed = true).also {
            every { it.observeLibraryBookIds() } returns ids
            coEvery { it.isInParrotCloud("last") } returns inCloud
        }
        val files = mockk<LibraryCopyFiles>().also {
            coEvery { it.deviceFile("last", BookType.EBOOK.value) } returns localFile
        }
        return home(get, clear, prefs, library, files) to clear
    }

    @Test
    fun `a last book gone from the library opens the Library and clears nothing`() {
        val (home, clear) = launch(LOCAL_SERVER_ID, flowOf(setOf("other")))
        home.checkOpenLastBookOnLaunch(null)
        assertEquals(emptyList(), home.navigationEvents.replayCache)
        verify(exactly = 0) { clear.invoke() }
    }

    @Test
    fun `a last book still in the library opens its reader`() {
        val (home, clear) = launch(LOCAL_SERVER_ID, flowOf(setOf("last", "other")))
        home.checkOpenLastBookOnLaunch(null)
        assertIs<HomeNavigationEvent.NavigateToReaderReplacing>(home.navigationEvents.replayCache.single())
        verify(exactly = 0) { clear.invoke() }
    }

    @Test
    fun `a local last book whose file went missing does not open a dead reader`() {
        val (home, clear) = launch(LOCAL_SERVER_ID, flowOf(setOf("last")), localFile = null)
        home.checkOpenLastBookOnLaunch(null)
        assertEquals(emptyList(), home.navigationEvents.replayCache)
        verify(exactly = 0) { clear.invoke() }
    }

    @Test
    fun `a last ebook recoverable from Parrot Cloud can still open its reader`() {
        val (home, clear) = launch(LOCAL_SERVER_ID, flowOf(setOf("last")), localFile = null, inCloud = true)
        home.checkOpenLastBookOnLaunch(null)
        assertIs<HomeNavigationEvent.NavigateToReaderReplacing>(home.navigationEvents.replayCache.single())
        verify(exactly = 0) { clear.invoke() }
    }

    @Test
    fun `a last book of another server opens its reader whatever the local library holds`() {
        val (home, clear) = launch("audiobookshelf", flowOf(emptySet()))
        home.checkOpenLastBookOnLaunch(null)
        assertIs<HomeNavigationEvent.NavigateToReaderReplacing>(home.navigationEvents.replayCache.single())
        verify(exactly = 0) { clear.invoke() }
    }

    @Test
    fun `a last book that reaches the library just after launch opens its reader`() {
        val ids = kotlinx.coroutines.flow.MutableStateFlow(setOf("other"))
        val (home, clear) = launch(LOCAL_SERVER_ID, ids)
        home.checkOpenLastBookOnLaunch(null)
        assertEquals(emptyList(), home.navigationEvents.replayCache)
        ids.value = setOf("last", "other")
        assertIs<HomeNavigationEvent.NavigateToReaderReplacing>(home.navigationEvents.replayCache.single())
        verify(exactly = 0) { clear.invoke() }
    }

    @Test
    fun `a last book that never reaches the library lets the grace period pass and opens nothing`() {
        val ids = kotlinx.coroutines.flow.MutableStateFlow(setOf("other"))
        val (home, clear) = launch(LOCAL_SERVER_ID, ids)
        home.checkOpenLastBookOnLaunch(null)
        dispatcher.scheduler.advanceTimeBy(1_400)
        assertEquals(emptyList(), home.navigationEvents.replayCache)
        dispatcher.scheduler.advanceTimeBy(200)
        dispatcher.scheduler.runCurrent()
        assertEquals(emptyList(), home.navigationEvents.replayCache)
        // The wait is over: the book arriving now no longer opens the reader.
        ids.value = setOf("last")
        assertEquals(emptyList(), home.navigationEvents.replayCache)
        verify(exactly = 0) { clear.invoke() }
    }

    // Documented: when the library ids cannot be read, the old behaviour stays and the reader opens.
    @Test
    fun `a failing library lookup keeps the old behaviour and opens the reader`() {
        val (home, clear) = launch(LOCAL_SERVER_ID, flow { error("database closed") })
        home.checkOpenLastBookOnLaunch(null)
        assertIs<HomeNavigationEvent.NavigateToReaderReplacing>(home.navigationEvents.replayCache.single())
        verify(exactly = 0) { clear.invoke() }
    }

    // QA-BUG-2661: after a forced setup on an install with a book open, "Open my library" opened that book's reader.
    @Test
    fun `arriving from setup never opens the last book even with Open last book on launch`() {
        val (home, clear) = launch(LOCAL_SERVER_ID, flowOf(setOf("last", "other")))
        home.checkOpenLastBookOnLaunch(null, afterSetup = true)
        assertEquals(emptyList(), home.navigationEvents.replayCache)
        verify(exactly = 0) { clear.invoke() }
    }
}
