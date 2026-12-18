package com.retro99.home.ui.home

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.get
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookWithProgressDomainModel
import com.retro99.books.domain.model.SeriesSourceFailure
import com.retro99.reader.domain.usecase.BooksProgressSnapshot
import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** What Home's view state says when the library loads, fails, or is not on screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewStatesTest {
    private val book = HomeBook("s1", "a", BookType.EBOOK, "A", null, null, 0.4, null, BookReadingState.Started, 1)
    private val failure: AppResult<List<HomeBook>> = Err(AppError.UnknownError(RuntimeException("offline")))

    /** A source that counts how often it is collected and how many collections are alive now. */
    private class Counted<T>(private val values: List<T>) {
        var starts = 0
        var active = 0
        val flow: Flow<T> = flow {
            starts++
            active++
            try {
                values.forEach { emit(it) }
                awaitCancellation()
            } finally {
                active--
            }
        }
    }

    private fun states(
        books: Flow<AppResult<List<HomeBook>>>,
        series: Flow<List<HomeSeriesNext>> = flowOf(emptyList()),
        initial: HomeViewState = HomeViewState(),
        retried: Flow<Unit> = emptyFlow(),
    ) = homeViewStates(initial, books, series, flowOf(null), flowOf(null), retried)

    private suspend fun Flow<HomeViewState>.lastState(): HomeViewState {
        var last = HomeViewState()
        try {
            collect { last = it }
        } catch (_: Throwable) {
        }
        return last
    }

    @Test
    fun `a library that fails before it answers is a failure and not an empty Home`() = runTest {
        val state = states(flowOf(failure)).first { it.loadFailed }
        assertTrue(state.loadFailed)
        assertFalse(state.loaded)
        assertTrue(state.books.isEmpty())
    }

    @Test
    fun `an empty library with a failed source is a failure and not an empty Home`() {
        val failed = BooksProgressSnapshot(emptyList(), listOf(SeriesSourceFailure("s1", AppError.UnknownError(RuntimeException("offline")))))
        assertTrue(homeLibraryRead(failed, emptyMap()).isErr)
        assertTrue(homeLibraryRead(BooksProgressSnapshot(emptyList(), emptyList()), emptyMap()).isOk)
    }

    @Test
    fun `a library with books and a failed source keeps its books`() {
        val entry = BookWithProgressDomainModel(
            BookDomainModel.LibraryBook("u", "s1", null, "T", null, null, null, null, "2026-01-01", null, emptyList()), null,
        )
        val partial = BooksProgressSnapshot(listOf(entry), listOf(SeriesSourceFailure("s2", AppError.UnknownError(RuntimeException("offline")))))
        assertEquals(1, homeLibraryRead(partial, emptyMap()).get()?.size)
    }

    @Test
    fun `Try again leaves the failure and shows loading until the library answers again`() = runTest {
        val books = flow<AppResult<List<HomeBook>>> {
            emit(failure)
            awaitCancellation()
        }
        val retried = MutableSharedFlow<Unit>()
        val seen = mutableListOf<HomeViewState>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { states(books, retried = retried).collect { seen += it } }
        runCurrent()
        assertTrue(seen.last().loadFailed)
        retried.emit(Unit)
        runCurrent()
        assertFalse(seen.last().loadFailed)
        assertFalse(seen.last().loaded)
        job.cancel()
    }

    @Test
    fun `a library that fails after it answered keeps the last books`() = runTest {
        val state = states(flowOf(Ok(listOf(book)), failure)).lastState()
        assertEquals(listOf(book), state.books)
        assertTrue(state.loaded)
    }

    @Test
    fun `a library that answers after a failure clears the failure`() = runTest {
        val state = states(flowOf(failure, Ok(listOf(book)))).lastState()
        assertFalse(state.loadFailed)
        assertTrue(state.loaded)
        assertEquals(listOf(book), state.books)
    }

    @Test
    fun `an empty library that answers is loaded and not failed`() = runTest {
        val state = states(flowOf(Ok(emptyList()))).first { it.loaded }
        assertFalse(state.loadFailed)
    }

    @Test
    fun `the series part is not loaded until it answers and the books do not wait for it`() = runTest {
        val series = MutableSharedFlow<List<HomeSeriesNext>>()
        val seen = mutableListOf<HomeViewState>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { states(flowOf(Ok(listOf(book))), series).collect { seen += it } }
        runCurrent()
        assertTrue(seen.last().loaded)
        assertFalse(seen.last().seriesLoaded)
        val next = HomeSeriesNext("s1", "n", "N", null, "S", null)
        series.emit(listOf(next))
        runCurrent()
        assertTrue(seen.last().seriesLoaded)
        assertEquals(listOf(next), seen.last().nextInSeries)
        job.cancel()
    }

    @Test
    fun `a series source that never answers releases Up next after three seconds`() = runTest {
        val series = Counted<List<HomeSeriesNext>>(emptyList())
        val other = book.copy(uuid = "b", title = "B", lastReadMillis = 0, copies = setOf(HomeCopy("s1", "b")))
        val seen = mutableListOf<HomeViewState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            states(flowOf(Ok(listOf(book, other))), series.flow).collect { seen += it }
        }
        runCurrent()
        advanceTimeBy(2_999)
        runCurrent()
        assertFalse(seen.last().seriesLoaded)
        advanceTimeBy(1)
        runCurrent()
        val state = seen.last()
        assertTrue(state.seriesLoaded, "Up next must stop waiting at 3000 ms even when the series source never answers")
        assertEquals(listOf(book, other), state.books)
        assertEquals(listOf("b"), selectHomeContent(state.books, state.nextInSeries, null, true).upNext.map { it.uuid })
        assertFalse(state.loadFailed)
        assertEquals(1, series.starts)
        assertEquals(1, series.active)
    }

    @Test
    fun `an empty Home stops waiting for a series source that never answers`() = runTest {
        val seen = mutableListOf<HomeViewState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            states(flowOf(Ok(emptyList())), flow { awaitCancellation() }).collect { seen += it }
        }
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()
        val state = seen.last()
        assertTrue(state.loaded)
        assertTrue(state.seriesLoaded, "Home must be allowed to show its empty state at 3000 ms")
        assertTrue(selectHomeContent(state.books, state.nextInSeries, null, true).isEmpty)
        assertFalse(state.loadFailed)
    }

    @Test
    fun `a late series answer fills Up next without returning to loading or dropping books`() = runTest {
        val next = HomeSeriesNext("s1", "n", "N", null, "S", null)
        val other = book.copy(uuid = "b", title = "B", lastReadMillis = 0, copies = setOf(HomeCopy("s1", "b")))
        val series = flow {
            delay(5_000)
            emit(listOf(next))
            delay(2_000)
            emit(emptyList())
            awaitCancellation()
        }
        val seen = mutableListOf<HomeViewState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            states(flowOf(Ok(listOf(book, other))), series).collect { seen += it }
        }
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()
        assertTrue(seen.last().seriesLoaded, "The series deadline must release Up next before the late answer")
        val released = seen.lastIndex
        val before = selectHomeContent(seen.last().books, seen.last().nextInSeries, null, true)
        advanceTimeBy(2_000)
        runCurrent()
        val after = selectHomeContent(seen.last().books, seen.last().nextInSeries, null, true)
        assertEquals(before.continueBook, after.continueBook)
        assertEquals(before.upNext, after.upNext.take(before.upNext.size))
        assertEquals(listOf("b", "n"), after.upNext.map { it.uuid })
        assertEquals(listOf(next), seen.last().nextInSeries)
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(seen.last().nextInSeries.isEmpty())
        assertTrue(seen.drop(released).all { it.loaded && it.seriesLoaded && it.books == listOf(book, other) })
    }

    @Test
    fun `a fast series answer is shown immediately and the deadline adds no state`() = runTest {
        val next = HomeSeriesNext("s1", "n", "N", null, "S", null)
        val series = flow {
            delay(250)
            emit(listOf(next))
            awaitCancellation()
        }
        val seen = mutableListOf<HomeViewState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            states(flowOf(Ok(listOf(book))), series).collect { seen += it }
        }
        runCurrent()
        advanceTimeBy(249)
        runCurrent()
        assertFalse(seen.last().seriesLoaded)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(seen.last().seriesLoaded)
        assertEquals(listOf(next), seen.last().nextInSeries)
        val answered = seen.toList()
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(answered, seen)
    }

    @Test
    fun `a series part that fails is loaded and keeps what it had`() = runTest {
        val next = HomeSeriesNext("s1", "n", "N", null, "S", null)
        val series = flow<List<HomeSeriesNext>> {
            emit(listOf(next))
            throw RuntimeException("offline")
        }
        val state = states(flowOf(Ok(emptyList())), series).lastState()
        assertTrue(state.seriesLoaded)
        assertEquals(listOf(next), state.nextInSeries)
    }

    @Test
    fun `nothing is read while Home is not shown and each source is read once while it is`() = runTest {
        val books = Counted<AppResult<List<HomeBook>>>(listOf(Ok(listOf(book))))
        val series = Counted(listOf(emptyList<HomeSeriesNext>()))
        val shared = states(books.flow, series.flow).shareWhileHomeShown(backgroundScope, HomeViewState())
        runCurrent()
        assertEquals(0, books.starts + series.starts)

        val first = launch(UnconfinedTestDispatcher(testScheduler)) { shared.collect {} }
        val second = launch(UnconfinedTestDispatcher(testScheduler)) { shared.collect {} }
        runCurrent()
        assertEquals(1, books.starts)
        assertEquals(1, series.starts)

        first.cancel()
        second.cancel()
        advanceTimeBy(HOME_STOP_TIMEOUT_MS + 1)
        runCurrent()
        assertEquals(0, books.active + series.active)

        val back = launch(UnconfinedTestDispatcher(testScheduler)) { shared.collect {} }
        runCurrent()
        assertEquals(2, books.starts)
        assertEquals(2, series.starts)
        assertEquals(1, books.active)
        back.cancel()
    }

    @Test
    fun `a quick return to Home does not read the library again`() = runTest {
        val books = Counted<AppResult<List<HomeBook>>>(listOf(Ok(listOf(book))))
        val shared = states(books.flow).shareWhileHomeShown(backgroundScope, HomeViewState())
        val first = launch(UnconfinedTestDispatcher(testScheduler)) { shared.collect {} }
        runCurrent()
        first.cancel()
        advanceTimeBy(HOME_STOP_TIMEOUT_MS - 1_000)
        val back = launch(UnconfinedTestDispatcher(testScheduler)) { shared.collect {} }
        runCurrent()
        assertEquals(1, books.starts)
        back.cancel()
    }

    @Test
    fun `coming back after a while shows the last content at once and not the loading blocks`() = runTest {
        val before = HomeViewState(books = listOf(book), loaded = true, seriesLoaded = true)
        val first = states(emptyFlow(), emptyFlow(), before).first()
        assertTrue(first.loaded)
        assertEquals(listOf(book), first.books)
    }
}
