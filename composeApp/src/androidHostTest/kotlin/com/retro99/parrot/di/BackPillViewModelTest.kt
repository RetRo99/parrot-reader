package com.retro99.parrot.di

import android.content.Context
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.SentenceVisibilityResult
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.reader.comic.ComicAction
import com.retro99.reader.ui.reader.ReaderCloseSource
import com.retro99.reader.ui.reader.ReaderIntent
import com.retro99.reader.ui.reader.ReaderOpenTrace
import com.retro99.reader.ui.reader.ReaderViewModel
import com.retro99.reader.ui.reader.ReaderViewState
import com.retro99.epub.api.OpenComic
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.runner.RunWith
import org.koin.core.component.get
import org.koin.core.parameter.parametersOf
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The "Back to where I was" pill through the real ReaderViewModel, with a fake controller that emits locators
 * (a book on screen is only a stream of places). The pill fades after three page changes counted from that stream.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackPillViewModelTest {
    private fun place(href: String, position: Int, page: Int? = null, pages: Int? = null) = LocatorState(
        href = href, type = "application/xhtml+xml", title = null, progression = 0.0, position = position,
        totalProgression = null, fragments = null,
        chapterInfo = if (page != null && pages != null) ChapterInfo(currentPage = page, totalPages = pages) else null,
    )

    private fun ui(href: String, position: Int) = PositionUiModel(
        createdAt = null, href = href, type = "application/xhtml+xml", title = null, progression = 0.0,
        position = position, totalProgression = null, chapterIndex = null, totalChapters = null,
    )

    /** A book controller that only emits what a test hands it, after the call returns, the way a page loads. */
    private class FakeBook : BookController {
        override val hasMediaOverlays = false
        override val currentLocator = MutableSharedFlow<LocatorState>(extraBufferCapacity = 64)
        override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> = MutableSharedFlow()
        override fun goToNextPage() = Unit
        override fun goToPreviousPage() = Unit
        override fun goToChapter(href: String) = Unit
        override fun goToLocator(locator: LocatorState) = Unit
        override fun setSettings(settings: ReaderSettingsUiModel) = Unit
        override fun goToPosition(position: PositionUiModel) = Unit
        override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = Unit
        override suspend fun checkSentenceVisibility(elementId: String) = SentenceVisibilityResult.FULLY_VISIBLE
        override suspend fun getChapterPageInfo(): ChapterInfo? = null
        override suspend fun getVisibleSentenceId(): String? = null
        override fun close() = Unit
    }

    private class Harness(val graph: RealAppGraph, val vm: ReaderViewModel, val book: FakeBook) {
        val state: ReaderViewState get() = vm.viewState.value
        fun emit(locator: LocatorState) { book.currentLocator.tryEmit(locator) }
    }

    private fun withReader(start: PositionUiModel, beforeObserving: (ReaderViewModel) -> Unit = {}, block: Harness.() -> Unit) {
        val graph = RealAppGraph()
        org.koin.core.context.GlobalContext.startKoin(graph.koinApplication)
        try {
            graph.koin.loadModules(
                listOf(
                    module {
                        single<Context> { RuntimeEnvironment.getApplication() }
                        single<BuildConfig> {
                            object : BuildConfig {
                                override val isDebug = true
                                override val versionName = "test"
                                override val versionCode = 1
                            }
                        }
                    },
                ),
                allowOverride = true,
            )
            val book = FakeBook()
            graph.koin.getOrCreateScope<ReaderScope>("book-1").declare<BookController>(book)
            val vm = graph.koin.get<ReaderViewModel> {
                parametersOf(
                    "server-1", "book-1", BookType.EBOOK, false,
                    { _: ReaderCloseSource -> }, { }, { }, ReaderOpenTrace(null, null), true, { }, { }, { _: String? -> },
                )
            }
            // A book on screen: the state a finished open leaves, without opening a file.
            val flow = vm.javaClass.superclass.getDeclaredField("_state").apply { isAccessible = true }
                .get(vm) as MutableStateFlow<ReaderViewState>
            flow.value = flow.value.copy(
                publicationState = PublicationState(publication = null, settings = ReaderSettingsUiModel(), position = start),
            )
            beforeObserving(vm)
            vm.javaClass.getDeclaredMethod("observeBookLocationChanges").apply { isAccessible = true }.invoke(vm)
            Harness(graph, vm, book).also { it.emit(place(start.href, start.position!!)) }.block()
        } finally {
            org.koin.core.context.GlobalContext.stopKoin()
            graph.close()
        }
    }

    private val home = ui("ch1.xhtml", 10)

    @Test
    fun `return keeps the first place until the navigator reports its arrival`() = withReader(home) {
        vm.onIntent(ReaderIntent.GoToChapter("ch3.xhtml", state.currentPosition))
        emit(place("ch3.xhtml", 30))
        vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", state.currentPosition))
        emit(place("ch5.xhtml", 50))
        assertEquals("ch1.xhtml", state.journeyReturn?.position?.href)

        vm.onIntent(ReaderIntent.ReturnToReadingPlace)
        assertNotNull(state.journeyReturn)
        assertNull(state.returnedReadingPlace)
        emit(place("ch5.xhtml", 51))
        assertNotNull(state.journeyReturn)
        assertNull(state.returnedReadingPlace)

        emit(place("ch1.xhtml", 10))
        assertNull(state.journeyReturn)
        assertEquals("ch1.xhtml", state.returnedReadingPlace?.position?.href)
    }

    @Test
    fun `a jump whose old place is still in flight keeps the pill after the landing and two settles`() =
        withReader(home) {
            vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
            assertNotNull(state.jumpOrigin)
            // The page still reports the old place once more, then lands, then two more pages settle.
            listOf(place("ch1.xhtml", 11), place("ch5.xhtml", 50), place("ch5.xhtml", 51), place("ch5.xhtml", 52))
                .forEach { emit(it) }
            assertNotNull(state.jumpOrigin, "The landing counted as a page change")
        }

    @Test
    fun `a jump then three swipes clears the pill`() =
        withReader(home) {
            vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
            listOf(place("ch5.xhtml", 50), place("ch5.xhtml", 51), place("ch5.xhtml", 52), place("ch5.xhtml", 53)).forEach { emit(it) }
            assertNull(state.jumpOrigin)
        }

    @Test
    fun `a landing that never matches still lets three page changes clear the pill`() =
        withReader(home) {
            // The page reports the chapter under another spelling, so the landing test never matches.
            vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
            (50..55).forEach { emit(place("OEBPS/ch5.xhtml", it)) }
            assertNull(state.jumpOrigin, "The pill stayed although the landing never matched")
        }

    @Test
    fun `a jump inside the same chapter then three swipes clears the pill`() =
        withReader(home) {
            vm.onIntent(ReaderIntent.GoToChapter("ch1.xhtml", home))
            listOf(place("ch1.xhtml", 40), place("ch1.xhtml", 41), place("ch1.xhtml", 42), place("ch1.xhtml", 43)).forEach { emit(it) }
            assertNull(state.jumpOrigin)
        }

    @Test
    fun `a font size change does not count as page changes`() =
        withReader(home) {
            vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
            emit(place("ch5.xhtml", 50))
            vm.onIntent(ReaderIntent.UpdateSettings(ReaderSettingsUiModel(fontSize = 1.4)))
            listOf(place("ch5.xhtml", 60), place("ch5.xhtml", 61), place("ch5.xhtml", 62)).forEach { emit(it) }
            assertNotNull(state.jumpOrigin, "The repagination counted as page changes")
        }

    @Test
    fun `a rotation that repaginates the chapter does not count as page changes`() =
        withReader(home) {
            vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
            emit(place("ch5.xhtml", 50, page = 4, pages = 20))
            // Turned sideways: the same chapter in fewer, wider pages.
            listOf(place("ch5.xhtml", 50, page = 7, pages = 12), place("ch5.xhtml", 51, page = 8, pages = 12), place("ch5.xhtml", 52, page = 9, pages = 12))
                .forEach { emit(it) }
            assertNotNull(state.jumpOrigin, "The rotation counted as page changes")
        }

    @Test
    fun `read aloud turning three pages by itself clears the pill like a swipe`() =
        withReader(home) {
            vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
            listOf(place("ch5.xhtml", 50), place("ch5.xhtml", 51), place("ch5.xhtml", 52), place("ch5.xhtml", 53)).forEach { emit(it) }
            assertNull(state.jumpOrigin)
        }

    @Test
    fun `closing the pill clears the origin and leaves the place where it is`() =
        withReader(home) {
            vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
            emit(place("ch5.xhtml", 50))
            val at = state.currentPosition
            vm.onIntent(ReaderIntent.DismissOrigin(search = false))
            assertNull(state.jumpOrigin)
            assertEquals(at, state.currentPosition)
        }

    @Test
    fun `a comic page jump then three pages shown clears the pill`() =
        withReader(ui("p00.jpg", 1), beforeObserving = { vm ->
            val pages = (0 until 30).map { "p%02d.jpg".format(it) }
            val comic = object : OpenComic {
                override val pages = pages
                override val rightToLeft = false
                override suspend fun page(index: Int): ByteArray? = null
                override fun close() = Unit
            }
            val controller = Class.forName("com.retro99.reader.ui.reader.comic.ComicBookController")
                .declaredConstructors.first { it.parameterCount == 2 }.apply { isAccessible = true }.newInstance(comic, 0)
            vm.javaClass.getDeclaredField("comicController").apply { isAccessible = true }.set(vm, controller)
        }) {
            vm.onIntent(ReaderIntent.Comic(ComicAction.GoTo(10)))
            assertNotNull(state.jumpOrigin)
            for (page in 11..13) vm.onIntent(ReaderIntent.Comic(ComicAction.Shown(page, twoPages = false)))
            assertNull(state.jumpOrigin, "Three pages after the jump did not clear the pill")
        }
}
