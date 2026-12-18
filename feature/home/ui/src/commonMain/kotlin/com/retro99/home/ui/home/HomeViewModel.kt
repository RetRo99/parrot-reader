package com.retro99.home.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.getOrElse
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.ui.BaseIntent
import com.retro99.base.ui.platform.firstDayOfWeek
import com.retro99.books.domain.BookFinishMarksRepository
import com.retro99.books.domain.model.continueSeries
import com.retro99.cloudaccount.domain.usecase.ObserveCloudAuthStateUseCase
import com.retro99.reader.domain.usecase.ObserveAllBooksWithProgressUseCase
import com.retro99.reader.domain.usecase.ObserveSeriesBrowseUseCase
import com.retro99.statistics.domain.ReadingGoalsRepository
import com.retro99.statistics.domain.model.StatisticsRange
import com.retro99.statistics.domain.usecase.GetStatisticsOverviewUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.MutableSharedFlow
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided

/** What Home reads: the library's books with their positions, the next book of each series, the goal line and the cloud note. */
data class HomeViewState(
    val books: List<HomeBook> = emptyList(),
    val nextInSeries: List<HomeSeriesNext> = emptyList(),
    /** False until the library has answered once: Home shows grey blocks, not an empty state. */
    val loaded: Boolean = false,
    /** False until the series part answers or fails or its three-second deadline passes: Up next holds a placeholder. */
    val seriesLoaded: Boolean = false,
    /** The library failed to load: with nothing loaded yet Home says so, it never says "Nothing to continue yet". */
    val loadFailed: Boolean = false,
    val goalLine: HomeGoalLine? = null,
    val cloudNote: HomeCloudNote? = null,
)

sealed interface HomeIntent : BaseIntent {
    /** Home came back to the front: today's minutes may have changed. */
    data object Resumed : HomeIntent

    /** "Try again" after the library failed to load. */
    data object Retry : HomeIntent
}

/**
 * Reads existing positions, finish marks, goals and Parrot Cloud sign-in; stores nothing. It reads
 * them only while Home is on screen ([shareWhileHomeShown]); the last state is kept for the next time.
 */
@KoinViewModel
class HomeViewModel(
    @Provided private val observeBooks: ObserveAllBooksWithProgressUseCase,
    @Provided private val observeSeries: ObserveSeriesBrowseUseCase,
    @Provided private val finishMarks: BookFinishMarksRepository,
    @Provided private val goalsRepository: ReadingGoalsRepository,
    @Provided private val getOverview: GetStatisticsOverviewUseCase,
    @Provided private val observeCloudAuthState: ObserveCloudAuthStateUseCase,
) : ViewModel() {
    private val goalsRefresh = MutableStateFlow(0)
    private val retries = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var last = HomeViewState()

    val viewState: StateFlow<HomeViewState> = flow {
        emitAll(
            homeViewStates(
                initial = last,
                books = observeLibrary(),
                series = observeSeries().map { snapshot -> continueSeries(snapshot.series).map { it.toHomeSeriesNext() } },
                cloud = observeCloudAuthState().map(::homeCloudNote),
                goal = observeGoalLine(),
                retried = retries,
            ),
        )
    }
        .onEach { last = it }
        .shareWhileHomeShown(viewModelScope, last)

    /** The library with its finish marks; "Try again" starts it afresh. A failure (a source that failed with nothing loaded) is an [Err], never an empty list. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeLibrary(): Flow<AppResult<List<HomeBook>>> = retries.onStart { emit(Unit) }.flatMapLatest {
        combine(observeBooks.observeSnapshot(), finishMarks.observeAll(), ::homeLibraryRead).catch { emit(Err(AppError.UnknownError(it))) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeGoalLine() = goalsRepository.observeGoals()
        .combine(goalsRefresh) { goals, _ -> goals }
        .flatMapLatest { goals ->
            flow {
                if (!goals.isAnySet) {
                    emit(null)
                } else {
                    val overview = try {
                        getOverview(StatisticsRange.WEEK, firstDayOfWeek(), goals = goals).getOrElse { null }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        null
                    }
                    emit(overview?.let { homeGoalLine(it.goals, it.currentStreak) })
                }
            }
        }

    fun onIntent(intent: HomeIntent) {
        when (intent) {
            HomeIntent.Resumed -> goalsRefresh.value += 1
            HomeIntent.Retry -> retries.tryEmit(Unit)
        }
    }
}
