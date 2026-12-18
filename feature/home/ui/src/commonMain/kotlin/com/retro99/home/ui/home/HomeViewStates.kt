package com.retro99.home.ui.home

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.fold
import com.retro99.books.domain.BookFinishMark
import com.retro99.reader.domain.usecase.BooksProgressSnapshot
import com.retro99.base.result.AppResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn

/** How long Home keeps reading after it left the screen, so a quick tab switch does not restart the library. */
const val HOME_STOP_TIMEOUT_MS = 5_000L

private typealias Change = (HomeViewState) -> HomeViewState

/**
 * Home's view state from its sources, starting at [initial] (the last state Home showed, so coming
 * back shows content at once). A failed library never says "empty": with nothing loaded it is
 * [HomeViewState.loadFailed], with books loaded the books stay. The series part counts as loaded
 * once it answered or failed, or after three seconds. Keep reading it for late answers.
 */
internal fun homeViewStates(
    initial: HomeViewState,
    books: Flow<AppResult<List<HomeBook>>>,
    series: Flow<List<HomeSeriesNext>>,
    cloud: Flow<HomeCloudNote?>,
    goal: Flow<HomeGoalLine?>,
    retried: Flow<Unit> = emptyFlow(),
): Flow<HomeViewState> = merge(
    books
        .map<AppResult<List<HomeBook>>, Change> { result ->
            { state -> result.fold({ state.copy(books = it, loaded = true, loadFailed = false) }, { state.copy(loadFailed = true) }) }
        }
        .catch { emit { it.copy(loadFailed = true) } },
    channelFlow<Change> {
        // Release the placeholders without cancelling the source: late answers still fill Up next.
        val deadline = launch {
            delay(3_000)
            send { it.copy(seriesLoaded = true) }
        }
        series
            .map<List<HomeSeriesNext>, Change> { next -> { it.copy(nextInSeries = next, seriesLoaded = true) } }
            .catch { emit { it.copy(seriesLoaded = true) } }
            .collect { change ->
                deadline.cancel()
                send(change)
            }
    },
    // "Try again": leave the failure now, so Home shows its loading blocks until the library answers again
    retried.map<Unit, Change> { { it.copy(loadFailed = false) } },
    cloud.map<HomeCloudNote?, Change> { note -> { it.copy(cloudNote = note) } }.catch { emit { it.copy(cloudNote = null) } },
    goal.map<HomeGoalLine?, Change> { line -> { it.copy(goalLine = line) } }.catch { emit { it.copy(goalLine = null) } },
).scan(initial) { state, change -> change(state) }

/** The library use case never returns an Err: a failed source is in `failures`. Nothing loaded and a source failed is a failure, not "empty". */
internal fun homeLibraryRead(snapshot: BooksProgressSnapshot, marks: Map<String, BookFinishMark>): AppResult<List<HomeBook>> =
    if (snapshot.books.isEmpty() && snapshot.failures.isNotEmpty()) {
        Err(snapshot.failures.first().error)
    } else {
        Ok(snapshot.books.map { it.toHomeBook(marks[it.book.uuid]) })
    }

/** Reads the sources only while Home is on screen (and [HOME_STOP_TIMEOUT_MS] after). */
internal fun Flow<HomeViewState>.shareWhileHomeShown(scope: CoroutineScope, initial: HomeViewState): StateFlow<HomeViewState> =
    stateIn(scope, SharingStarted.WhileSubscribed(HOME_STOP_TIMEOUT_MS), initial)
