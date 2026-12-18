package com.retro99.parrot.di

import android.content.Context
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.model.toUiModel
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.SentenceVisibilityResult
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.reader.BookTab
import com.retro99.reader.ui.reader.JumpKind
import com.retro99.reader.ui.reader.ReaderCloseSource
import com.retro99.reader.ui.reader.ReaderIntent
import com.retro99.reader.ui.reader.ReaderOpenTrace
import com.retro99.reader.ui.reader.ReaderSearchResult
import com.retro99.reader.ui.reader.ReaderViewModel
import com.retro99.reader.ui.reader.ReaderViewState
import com.retro99.reader.ui.reader.comic.ComicAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.koin.core.component.get
import org.koin.core.parameter.parametersOf
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * R3 round 1, item 1: every jump kind through the real ReaderViewModel leaves a return point and tells read aloud it is
 * deliberate (QA-BUG-0724); Back, Forward, the pill and the Book panel's tabs. Deleting a leaveReturnPoint call fails one of these.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReturnWiringViewModelTest {
    private fun place(href: String, position: Int) = LocatorState(
        href = href, type = "application/xhtml+xml", title = null, progression = 0.0, position = position,
        totalProgression = null, fragments = null, chapterInfo = ChapterInfo(currentPage = position, totalPages = 100),
    )

    private fun ui(href: String, position: Int) = PositionUiModel(
        createdAt = null, href = href, type = "application/xhtml+xml", title = null, progression = 0.0,
        position = position, totalProgression = null, chapterIndex = null, totalChapters = null,
    )

    private class FakeBook : BookController {
        val moves = mutableListOf<PositionUiModel>()
        val chapters = mutableListOf<String>()
        override val hasMediaOverlays = false
        override val currentLocator = MutableSharedFlow<LocatorState>(extraBufferCapacity = 64)
        override val linkJumps = MutableSharedFlow<LocatorState?>(extraBufferCapacity = 64)
        override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> = MutableSharedFlow()
        override fun goToNextPage() = Unit
        override fun goToPreviousPage() = Unit
        override fun goToChapter(href: String) { chapters += href }
        override fun goToLocator(locator: LocatorState) = Unit
        override fun setSettings(settings: ReaderSettingsUiModel) = Unit
        override fun goToPosition(position: PositionUiModel) { moves += position }
        override fun goToSearchResult(result: ReaderSearchResult) = Unit
        override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = Unit
        override suspend fun checkSentenceVisibility(elementId: String) = SentenceVisibilityResult.FULLY_VISIBLE
        override suspend fun getChapterPageInfo(): ChapterInfo? = null
        override suspend fun getVisibleSentenceId(): String? = null
        override fun close() = Unit
    }

    private class Harness(val vm: ReaderViewModel, val book: FakeBook, val flow: MutableStateFlow<ReaderViewState>) {
        var deliberate = 0
        val state: ReaderViewState get() = vm.viewState.value
        fun setState(change: (ReaderViewState) -> ReaderViewState) { flow.value = change(flow.value) }
        val back get() = state.returnHistory.back
        val forward get() = state.returnHistory.forward
        fun emit(locator: LocatorState) { book.currentLocator.tryEmit(locator); idle() }
        fun jumpByLink(from: LocatorState) { book.linkJumps.tryEmit(from); idle() }
        fun idle() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val closeRequested: Boolean
            get() = vm.javaClass.getDeclaredField("hasRequestedClose").apply { isAccessible = true }.getBoolean(vm)
    }

    private fun withReader(start: PositionUiModel, block: Harness.() -> Unit) {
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
            val flow = vm.javaClass.superclass.getDeclaredField("_state").apply { isAccessible = true }
                .get(vm) as MutableStateFlow<ReaderViewState>
            flow.value = flow.value.copy(
                publicationState = PublicationState(publication = null, settings = ReaderSettingsUiModel(), position = start),
            )
            val harness = Harness(vm, book, flow)
            // The tracker counts every call of the read-aloud hook, in place of the one that needs a read-aloud controller.
            vm.javaClass.getDeclaredField("returns").apply { isAccessible = true }.set(vm, tracker(harness))
            vm.javaClass.getDeclaredMethod("observeBookLocationChanges").apply { isAccessible = true }.invoke(vm)
            harness.also { it.emit(place(start.href, start.position!!)) }.block()
        } finally {
            org.koin.core.context.GlobalContext.stopKoin()
            graph.close()
        }
    }

    private fun tracker(harness: Harness): Any = Class.forName("com.retro99.reader.ui.reader.ReturnTracker")
        .getDeclaredConstructor(Function0::class.java).newInstance({ harness.deliberate++ })

    private val home = ui("ch1.xhtml", 10)

    private fun result(index: Int) = ReaderSearchResult(
        href = "ch7.xhtml", type = "application/xhtml+xml", title = null, progression = 0.5, position = 70 + index,
        totalProgression = 0.7, before = "", match = "word", after = "", index = index, locatorJson = "{}",
    )

    @Test
    fun `a Contents jump leaves a return point and is deliberate`() = withReader(home) {
        vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
        assertEquals(listOf(JumpKind.CONTENTS), back.map { it.kind })
        assertEquals("ch1.xhtml", back.single().place.href)
        assertTrue(deliberate >= 1, "read aloud was not told")
    }

    @Test
    fun `a Marks jump leaves a return point and is deliberate`() = withReader(home) {
        vm.javaClass.getDeclaredMethod("goToSaved", ReaderSearchResult::class.java)
            .apply { isAccessible = true }.invoke(vm, result(0))
        assertEquals(listOf(JumpKind.MARK), back.map { it.kind })
        assertTrue(deliberate >= 1, "read aloud was not told")
    }

    @Test
    fun `the first search result leaves a return point and stepping to the next leaves none`() = withReader(home) {
        vm.onIntent(ReaderIntent.GoToSearchResult(result(0)))
        assertTrue(back.isEmpty(), "the landing has not been reported yet")
        emit(place("ch7.xhtml", 70))
        assertEquals(listOf(JumpKind.SEARCH), back.map { it.kind })
        val told = deliberate
        assertTrue(told >= 1, "read aloud was not told")
        setState { it.copy(bookSearchResults = listOf(result(0), result(1))) }
        vm.onIntent(ReaderIntent.NextSearchResult) // the find bar's Next
        assertEquals(listOf(JumpKind.SEARCH), back.map { it.kind })
        assertTrue(deliberate > told, "a search step is deliberate too")
    }

    // QA-BUG-0828: a result picked from the Search tab list after the first is a fresh jump, not a Next step.
    @Test
    fun `picking another result from the Search list leaves a return point for the place between`() = withReader(home) {
        vm.onIntent(ReaderIntent.GoToSearchResult(result(0)))
        emit(place("ch7.xhtml", 70))
        emit(place("ch7.xhtml", 75)) // the reader read on a little, then reopened Search
        vm.onIntent(ReaderIntent.GoToSearchResult(result(1)))
        emit(place("ch7.xhtml", 71))
        assertEquals(listOf("ch1.xhtml", "ch7.xhtml"), back.map { it.place.href })
        assertEquals(75, back.last().place.position)
    }

    @Test
    fun `picking the selected result again preserves Forward only while still on its page`() = withReader(home) {
        val hit = result(0)
        vm.onIntent(ReaderIntent.GoToSearchResult(hit))
        emit(place("ch7.xhtml", 70))
        vm.onIntent(ReaderIntent.ReturnBack)
        emit(place("ch1.xhtml", 10))
        emit(place("ch7.xhtml", 70)) // reading back to the hit leaves the last search selection intact
        assertEquals(hit.index, state.selectedSearchIndex)
        assertEquals(listOf(70), forward.map { it.place.position })

        vm.onIntent(ReaderIntent.GoToSearchResult(hit))
        emit(place("ch7.xhtml", 70))
        assertTrue(back.isEmpty())
        assertEquals(listOf(70), forward.map { it.place.position })

        vm.onIntent(ReaderIntent.GoToNextPage)
        emit(place("ch7.xhtml", 75))
        vm.onIntent(ReaderIntent.GoToSearchResult(hit))
        emit(place("ch7.xhtml", 70))
        assertEquals(listOf(75), back.map { it.place.position })
        assertTrue(forward.isEmpty())
    }

    @Test
    fun `another search hit in the same viewport preserves Forward`() = withReader(home) {
        val visible = place("ch7.xhtml", 70).copy(progression = 0.2)
        vm.onIntent(ReaderIntent.GoToSearchResult(result(0)))
        emit(visible)
        vm.onIntent(ReaderIntent.ReturnBack)
        emit(place("ch1.xhtml", 10))
        emit(visible)
        assertEquals(listOf(70), forward.map { it.place.position })

        vm.onIntent(ReaderIntent.GoToSearchResult(result(1)))
        emit(visible) // another hit, with its own progression and bucket, lands on the same screen

        assertTrue(back.isEmpty())
        assertEquals(listOf(70), forward.map { it.place.position })
    }

    @Test
    fun `reselecting a search hit from another viewport in the same position bucket leaves Back`() = withReader(home) {
        val landing = place("ch7.xhtml", 70).copy(progression = 0.2, chapterInfo = ChapterInfo(currentPage = 10, totalPages = 100))
        val readOn = landing.copy(progression = 0.26, chapterInfo = ChapterInfo(currentPage = 11, totalPages = 100))
        val hit = result(0)
        vm.onIntent(ReaderIntent.GoToSearchResult(hit))
        emit(landing)
        emit(readOn)

        vm.onIntent(ReaderIntent.GoToSearchResult(hit))
        emit(landing)

        assertEquals(listOf("ch1.xhtml", "ch7.xhtml"), back.map { it.place.href })
        assertEquals(readOn.progression, back.last().place.progression)
    }

    @Test
    fun `Back visits consecutive Search list landings in one position bucket`() = withReader(ui("ch7.xhtml", 70)) {
        val origin = place("ch7.xhtml", 70).copy(progression = 0.2, chapterInfo = ChapterInfo(currentPage = 10, totalPages = 100))
        val firstLanding = origin.copy(progression = 0.26, chapterInfo = ChapterInfo(currentPage = 11, totalPages = 100))
        val secondLanding = origin.copy(progression = 0.32, chapterInfo = ChapterInfo(currentPage = 12, totalPages = 100))
        emit(origin)
        vm.onIntent(ReaderIntent.GoToSearchResult(result(0)))
        emit(firstLanding)
        vm.onIntent(ReaderIntent.GoToSearchResult(result(1)))
        emit(secondLanding)

        vm.onIntent(ReaderIntent.ReturnBack)
        assertEquals(firstLanding.progression, book.moves.last().progression)
        emit(firstLanding)
        vm.onIntent(ReaderIntent.ReturnBack)
        assertEquals(origin.progression, book.moves.last().progression)
    }

    @Test
    fun `Next before the first search landing leaves the original way back`() = withReader(home) {
        val first = result(0)
        val next = result(1).copy(href = "ch8.xhtml", position = 80)
        setState { it.copy(bookSearchResults = listOf(first, next)) }

        vm.onIntent(ReaderIntent.GoToSearchResult(first))
        assertTrue(back.isEmpty(), "the first jump has not reported a location")
        vm.onIntent(ReaderIntent.NextSearchResult)
        assertEquals(next.index, state.selectedSearchIndex)
        assertTrue(back.isEmpty(), "the replacement jump still has to land")
        emit(place("ch8.xhtml", 80))

        assertEquals(listOf("ch1.xhtml"), back.map { it.place.href })
        vm.onIntent(ReaderIntent.ReturnBack)
        assertEquals("ch1.xhtml", book.moves.last().href)
    }

    @Test
    fun `an ordinary turn after a search pick with no landing report leaves no point`() = withReader(ui("ch7.xhtml", 70)) {
        vm.onIntent(ReaderIntent.GoToSearchResult(result(0)))
        vm.onIntent(ReaderIntent.GoToNextPage)
        emit(place("ch7.xhtml", 71))
        assertTrue(back.isEmpty())
    }

    @Test
    fun `a slow search jump still leaves Back after an unchanged locator report`() = withReader(ui("ch7.xhtml", 70)) {
        vm.onIntent(ReaderIntent.GoToSearchResult(result(0)))
        emit(place("ch7.xhtml", 70))
        assertTrue(back.isEmpty(), "the old viewport is not a landing")
        // Wait past the former two-second cutoff using the same monotonic clock as the reader.
        Thread.sleep(2_200L)
        emit(place("ch7.xhtml", 72))

        assertEquals(listOf(70), back.map { it.place.position })
    }

    @Test
    fun `starting a new search drops an unreported landing from the old query`() = withReader(home) {
        vm.onIntent(ReaderIntent.GoToSearchResult(result(0)))
        vm.onIntent(ReaderIntent.SearchBook("a different query", submitOnly = true))
        assertNull(state.selectedSearchIndex)
        emit(place("ch7.xhtml", 70))

        assertTrue(back.isEmpty())
    }

    private fun comicOf(vararg pages: String) = object : com.retro99.epub.api.OpenComic {
        override val pages = pages.toList()
        override val rightToLeft = false
        override suspend fun page(index: Int): ByteArray? = null
        override fun close() = Unit
    }

    private fun Harness.useComic(vararg pages: String) {
        val controller = Class.forName("com.retro99.reader.ui.reader.comic.ComicBookController")
            .declaredConstructors.first { it.parameterCount == 2 }.apply { isAccessible = true }.newInstance(comicOf(*pages), 0)
        vm.javaClass.getDeclaredField("comicController").apply { isAccessible = true }.set(vm, controller)
    }

    // QA-BUG-0826: comic page GoTo
    @Test
    fun `a comic page jump leaves a return point`() = withReader(ui("p00.jpg", 1)) {
        useComic(*(0 until 30).map { "p%02d.jpg".format(it) }.toTypedArray())
        vm.onIntent(ReaderIntent.Comic(com.retro99.reader.ui.reader.comic.ComicAction.GoTo(10)))
        assertEquals(listOf("p00.jpg"), back.map { it.place.href })
        assertTrue(deliberate >= 1, "read aloud was not told")
    }

    @Test
    fun `a comic go to the page already shown leaves no return point`() = withReader(ui("p00.jpg", 1)) {
        useComic("p00.jpg", "p01.jpg")
        vm.onIntent(ReaderIntent.Comic(com.retro99.reader.ui.reader.comic.ComicAction.GoTo(0)))
        assertTrue(back.isEmpty())
    }

    @Test
    fun `a visible facing comic page preserves Back and Forward`() = withReader(ui("p01.jpg", 2)) {
        useComic("p00.jpg", "p01.jpg", "p02.jpg", "p03.jpg", "p04.jpg")
        vm.onIntent(ReaderIntent.Comic(ComicAction.Shown(page = 1, twoPages = true)))
        vm.onIntent(ReaderIntent.Comic(ComicAction.GoTo(3)))
        assertEquals(listOf("p01.jpg"), back.map { it.place.href })
        emit(place("p03.jpg", 4))
        vm.onIntent(ReaderIntent.ReturnBack)
        emit(place("p01.jpg", 2))
        vm.onIntent(ReaderIntent.Comic(ComicAction.Shown(page = 1, twoPages = true)))
        assertEquals(listOf("p03.jpg"), forward.map { it.place.href })

        vm.onIntent(ReaderIntent.Comic(ComicAction.GoTo(2)))

        assertTrue(back.isEmpty())
        assertEquals(listOf("p03.jpg"), forward.map { it.place.href })
    }

    // QA-BUG-0826: a place applied from the Positions panel moves the open reader.
    @Test
    fun `a position applied from the Positions panel leaves a return point`() = withReader(home) {
        val applied = MutableSharedFlow<Any?>(replay = 1)
        setField(vm, "observeAppliedPositionUseCase",
            construct("com.retro99.reader.domain.usecase.ObserveAppliedPositionUseCase", positionDb(flow = applied)))
        vm.javaClass.getDeclaredMethod("observeAppliedPositions").apply { isAccessible = true }.invoke(vm)
        applied.tryEmit(positionEntity("ch9.xhtml", 90, 0.9))
        idle()
        assertEquals(listOf("ch9.xhtml"), book.moves.map { it.href })
        assertEquals(listOf("ch1.xhtml"), back.map { it.place.href })
    }

    @Test
    fun `a position applied within the same bucket leaves a return point when progression differs`() = withReader(home) {
        val current = place("ch1.xhtml", 10).copy(progression = 0.2)
        emit(current)
        val applied = MutableSharedFlow<Any?>(replay = 1)
        setField(vm, "observeAppliedPositionUseCase",
            construct("com.retro99.reader.domain.usecase.ObserveAppliedPositionUseCase", positionDb(flow = applied)))
        vm.javaClass.getDeclaredMethod("observeAppliedPositions").apply { isAccessible = true }.invoke(vm)
        applied.tryEmit(positionEntity("ch1.xhtml", 10, 0.4))
        idle()

        assertEquals(0.4, book.moves.single().progression)
        assertEquals(current.progression, back.single().place.progression)
    }

    @Test
    fun `Back and Forward preserve successive applied positions within one bucket`() = withReader(home) {
        val current = place("ch1.xhtml", 10)
        emit(current.copy(progression = 0.2, totalProgression = 0.2))
        val applied = MutableSharedFlow<Any?>(replay = 1)
        setField(vm, "observeAppliedPositionUseCase",
            construct("com.retro99.reader.domain.usecase.ObserveAppliedPositionUseCase", positionDb(flow = applied)))
        vm.javaClass.getDeclaredMethod("observeAppliedPositions").apply { isAccessible = true }.invoke(vm)

        applied.tryEmit(positionEntity("ch1.xhtml", 10, 0.4))
        idle()
        emit(current.copy(progression = 0.4, totalProgression = 0.4))
        applied.tryEmit(positionEntity("ch1.xhtml", 10, 0.6))
        idle()
        emit(current.copy(progression = 0.6, totalProgression = 0.6))

        vm.onIntent(ReaderIntent.ReturnBack)
        assertEquals(0.4, book.moves.last().progression)
        emit(current.copy(progression = 0.4, totalProgression = 0.4))
        vm.onIntent(ReaderIntent.ReturnBack)
        assertEquals(0.2, book.moves.last().progression)
        emit(current.copy(progression = 0.2, totalProgression = 0.2))
        vm.onIntent(ReaderIntent.ReturnForward)
        assertEquals(0.4, book.moves.last().progression)
        emit(current.copy(progression = 0.4, totalProgression = 0.4))
        vm.onIntent(ReaderIntent.ReturnForward)
        assertEquals(0.6, book.moves.last().progression)
    }

    // QA-BUG-0826: a side of the position-conflict prompt that moves the reader.
    private fun Harness.conflictPrompt() {
        setField(vm, "resolvePositionConflictUseCase", construct(
            "com.retro99.reader.domain.usecase.ResolvePositionConflictUseCase",
            positionDb(stored = positionEntity("ch1.xhtml", 10, 0.1)),
            com.retro99.server.api.InstallationDeviceIdentity { com.retro99.server.api.SourceDeviceIdentity("device", "Phone") },
            com.retro99.reader.domain.usecase.PositionChoiceStore(com.retro99.preferences.testing.InMemoryPreferences()),
            proxy(com.retro99.server.api.ServerRegistry::class.java) { _, _ -> null },
        ))
        val local = domainPosition("ch1.xhtml", 10, 0.1)
        val remote = domainPosition("ch9.xhtml", 90, 0.9)
        setState {
            it.copy(positionConflict = com.retro99.reader.ui.model.PositionConflictUiModel(
                local.toUiModel(), remote.toUiModel(), com.retro99.reader.domain.model.ReadingProgressResult.Conflict(local, remote)))
        }
    }

    @Test
    fun `choosing the other side of the position conflict leaves a return point`() = withReader(home) {
        conflictPrompt()
        vm.onIntent(ReaderIntent.UseRemotePosition)
        idle()
        assertEquals(listOf("ch9.xhtml"), book.moves.map { it.href })
        assertEquals(listOf("ch1.xhtml"), back.map { it.place.href })
    }

    @Test
    fun `keeping the same side of the position conflict leaves no return point`() = withReader(home) {
        emit(place("ch1.xhtml", 10).copy(progression = 0.1, totalProgression = 0.1))
        conflictPrompt()
        vm.onIntent(ReaderIntent.UseLocalPosition)
        idle()
        assertTrue(back.isEmpty(), "the reader stayed where it was")
    }

    private fun setField(target: Any, name: String, value: Any?) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    private fun construct(className: String, vararg args: Any?): Any = Class.forName(className).declaredConstructors
        .first { it.parameterCount == args.size && !it.isSynthetic }.apply { isAccessible = true }.newInstance(*args)

    @Suppress("UNCHECKED_CAST")
    private fun <T> proxy(type: Class<T>, answer: (String, Array<out Any?>?) -> Any?): T =
        java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            val value = answer(method.name, args)
            when {
                value != null -> value
                method.returnType == java.lang.Boolean.TYPE -> false
                method.returnType.isPrimitive -> java.lang.reflect.Array.get(java.lang.reflect.Array.newInstance(method.returnType, 1), 0)
                else -> null
            }
        } as T

    private fun positionEntity(href: String, position: Int, total: Double): com.retro99.database.api.books.PositionEntity =
        proxy(com.retro99.database.api.books.PositionEntity::class.java) { name, _ ->
            when (name) {
                "getBookUuid" -> "book-1"
                "getLocatorHref" -> href
                "getPosition" -> position
                "getTotalProgression", "getProgression" -> total
                "getOrigin" -> com.retro99.database.api.books.PositionEntity.ORIGIN_MANUAL
                "getObservedAt" -> "2999-01-01T00:00:00Z" // after "now": the panel applied it just now
                else -> null
            }
        }

    private fun domainPosition(href: String, position: Int, total: Double) =
        com.retro99.reader.domain.model.PositionDomainModel(
            bookUuid = "book-1", serverId = "server-1", timestamp = null, createdAt = null, updatedAt = null,
            locatorHref = href, locatorType = "application/xhtml+xml", locatorTitle = null, locatorTarget = null,
            audioTimestampMs = null, chapterIndex = null, progression = total, totalChapters = null,
            totalDurationMs = null, totalProgression = total, position = position,
        )

    private fun positionDb(
        flow: kotlinx.coroutines.flow.Flow<Any?>? = null,
        stored: com.retro99.database.api.books.PositionEntity? = null,
    ): com.retro99.database.api.books.PositionDatabase = proxy(com.retro99.database.api.books.PositionDatabase::class.java) { name, _ ->
        when (name) {
            "observePositionByBookUuid" -> flow
            "getPositionByBookUuid" -> stored
            "resolvePositionConflict" -> true
            else -> null
        }
    }

    @Test
    fun `a scrub finish leaves a return point and is deliberate`() = withReader(home) {
        vm.onIntent(ReaderIntent.SeekToChapterProgress(0.8))
        assertEquals(listOf(JumpKind.SCRUB), back.map { it.kind })
        assertTrue(deliberate >= 1, "read aloud was not told")
    }

    @Test
    fun `a link jump leaves a return point and is deliberate`() = withReader(home) {
        jumpByLink(place("ch1.xhtml", 10))
        assertEquals(listOf(JumpKind.LINK), back.map { it.kind })
        assertTrue(deliberate >= 1, "read aloud was not told")
    }

    @Test
    fun `a link jump leaves the page before the jump even when the reader already moved`() = withReader(home) {
        emit(place("ch9.xhtml", 90)) // the page moved before the event is handled
        jumpByLink(place("ch1.xhtml", 10))
        assertEquals("ch1.xhtml", back.single().place.href)
    }

    @Test
    fun `Back goes to the place left and Forward returns`() = withReader(home) {
        vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
        emit(place("ch5.xhtml", 50))
        val told = deliberate
        vm.onIntent(ReaderIntent.ReturnBack)
        assertEquals("ch1.xhtml", book.moves.last().href)
        assertTrue(back.isEmpty() && forward.size == 1)
        assertTrue(deliberate > told, "Back is deliberate")
        val toldBack = deliberate
        vm.onIntent(ReaderIntent.ReturnForward)
        assertEquals("ch5.xhtml", book.moves.last().href)
        assertTrue(back.size == 1 && forward.isEmpty())
        assertTrue(deliberate > toldBack, "Forward is deliberate")
    }

    @Test
    fun `Back and Forward with nothing to go to do nothing`() = withReader(home) {
        vm.onIntent(ReaderIntent.ReturnBack)
        vm.onIntent(ReaderIntent.ReturnForward)
        assertTrue(book.moves.isEmpty())
        assertEquals(0, deliberate)
    }

    @Test
    fun `the pill going back uses the return point up and makes it the way forward`() = withReader(home) {
        vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
        emit(place("ch5.xhtml", 50))
        vm.onIntent(ReaderIntent.ReturnToJumpOrigin)
        assertTrue(back.isEmpty(), "the point the pill returned to stayed")
        assertEquals("ch5.xhtml", forward.single().place.href)
    }

    @Test
    fun `system Back with the Book panel open closes the panel and then the reader`() = withReader(home) {
        vm.onIntent(ReaderIntent.ToggleToc)
        assertTrue(state.isContentsVisible)
        vm.onSystemBack()
        assertTrue(!state.isContentsVisible && !state.isBookSearchVisible, "the panel stayed open")
        assertTrue(!closeRequested, "the reader closed under an open panel")
        vm.onSystemBack()
        assertTrue(closeRequested)
    }

    @Test
    fun `system Back with the Search tab open closes the panel and then the reader`() = withReader(home) {
        vm.onIntent(ReaderIntent.ToggleBookSearch)
        assertTrue(state.isBookSearchVisible)
        vm.onSystemBack()
        assertTrue(!state.isContentsVisible && !state.isBookSearchVisible, "the panel stayed open")
        assertTrue(!closeRequested, "the reader closed under an open panel")
    }

    @Test
    fun `a run of scrubber accessibility steps leaves one return point`() = withReader(home) {
        // TalkBack steps the slider, and each step finishes: five jumps, each from a new page.
        for (step in 1..5) {
            vm.onIntent(ReaderIntent.SeekToChapterProgress(step / 10.0))
            emit(place("ch1.xhtml", 10 + step * 5))
        }
        assertEquals(1, back.size)
        assertEquals(10, back.single().place.position, "the one point is where the run began")
    }

    @Test
    fun `switching tabs never leaves the Book panel closed in between`() = withReader(home) {
        val seen = mutableListOf<Boolean>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { vm.viewState.collect { seen += it.isContentsVisible || it.isBookSearchVisible } }
        vm.onIntent(ReaderIntent.ToggleBookSearch)
        seen.clear()
        for (tab in listOf(BookTab.CONTENTS, BookTab.SEARCH, BookTab.MARKS, BookTab.SEARCH, BookTab.CONTENTS)) {
            vm.onIntent(ReaderIntent.SelectBookTab(tab))
        }
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        assertTrue(seen.isNotEmpty() && seen.all { it }, "the panel was closed for a moment: $seen")
    }

    private fun Harness.threeChapters() = setState { it.copy(tableOfContents = listOf("ch1.xhtml", "ch2.xhtml", "ch3.xhtml").map { href -> TocItemUiModel(href, href) }) }

    @Test
    fun `Next chapter and Previous chapter leave no return point`() = withReader(ui("ch2.xhtml", 20)) {
        threeChapters()
        vm.onIntent(ReaderIntent.GoToNextChapter)
        assertEquals(listOf("ch3.xhtml"), book.chapters, "Next chapter did not move")
        assertTrue(back.isEmpty(), "Next chapter left a return point: ${back.map { it.place.href }}")
        emit(place("ch3.xhtml", 30))
        vm.onIntent(ReaderIntent.GoToPreviousChapter)
        assertEquals(listOf("ch3.xhtml", "ch2.xhtml"), book.chapters, "Previous chapter did not move")
        assertTrue(back.isEmpty(), "Previous chapter left a return point: ${back.map { it.place.href }}")
    }

    @Test
    fun `a jump from Contents still leaves a return point next to the chapter buttons`() = withReader(ui("ch2.xhtml", 20)) {
        threeChapters()
        vm.onIntent(ReaderIntent.GoToNextChapter)
        vm.onIntent(ReaderIntent.GoToChapter("ch1.xhtml", ui("ch2.xhtml", 20)))
        assertEquals(listOf(JumpKind.CONTENTS), back.map { it.kind })
    }

    @Test
    fun `Back then Forward then Back visits the same places each time`() = withReader(home) {
        vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
        emit(place("ch5.xhtml", 50))
        vm.onIntent(ReaderIntent.ReturnBack)
        emit(place("ch1.xhtml", 10))
        vm.onIntent(ReaderIntent.ReturnForward)
        emit(place("ch5.xhtml", 50))
        vm.onIntent(ReaderIntent.ReturnBack)
        assertEquals(listOf("ch1.xhtml", "ch5.xhtml", "ch1.xhtml"), book.moves.map { it.href })
        assertTrue(back.isEmpty() && forward.size == 1, "back ${back.size} forward ${forward.size}")
    }

    @Test
    fun `Forward drops the pill's origin as Back does`() = withReader(home) {
        vm.onIntent(ReaderIntent.GoToChapter("ch5.xhtml", home))
        emit(place("ch5.xhtml", 50))
        vm.onIntent(ReaderIntent.ReturnBack)
        assertNull(state.jumpOrigin, "Back left the pill's origin")
        emit(place("ch1.xhtml", 10))
        setState { it.copy(jumpOrigin = ui("ch3.xhtml", 30)) } // an origin set while the reader sat at the old place
        vm.onIntent(ReaderIntent.ReturnForward)
        assertNull(state.jumpOrigin, "Forward left the pill's origin")
    }
}
