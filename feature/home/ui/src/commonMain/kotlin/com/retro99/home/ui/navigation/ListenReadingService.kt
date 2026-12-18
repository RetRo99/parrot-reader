package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.NowPlayingProvider
import com.retro99.reader.ui.reader.VisibleReaders
import com.retro99.statistics.domain.OpenReadingSession
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TimeSource

/**
 * The reading time of Home's Listen (QA-BUG-1021), tied to the playback and not to Home's ViewModel (round 8, item 6b): one per
 * process, so a destroyed Home with the voice still playing in the service keeps counting, and the end of the playback ends the session.
 */
@Single
class ListenReadingService(
    @Provided nowPlaying: NowPlayingProvider,
    @Provided private val openReadingSession: OpenReadingSession,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val tracker = ListenReadingTracker(
        time = ListenReadingTime(
            sessions = object : ListenReadingTime.Sessions {
                override fun open(sessionSoFar: () -> ReadingSessionDomainModel?): String = openReadingSession.open(sessionSoFar)
                override fun close(id: String, session: ReadingSessionDomainModel?) {
                    // Undispatched: the session is kept before anything can go, as the reader does.
                    scope.launch(NonCancellable, start = CoroutineStart.UNDISPATCHED) { openReadingSession.close(id, session) }
                }
            },
            wallClock = { Clock.System.now().toEpochMilliseconds() },
            elapsed = TimeSource.Monotonic.markNow().let { origin -> { origin.elapsedNow().inWholeMilliseconds } },
            dayOf = { ms -> Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.currentSystemDefault()).date.toEpochDays().toLong() },
        ),
        scope = scope,
        nowPlayingInfo = nowPlaying.nowPlayingInfo,
        sessionPlaying = { nowPlaying.isSessionPlaying },
        visibleReaders = VisibleReaders.books,
        checkpoint = { openReadingSession.checkpoint() },
    )

    /** The hidden reader's voice for [bookUuid] played: its playing time counts from now on. */
    fun voiceStarted(bookUuid: String, bookType: BookType) = tracker.voiceStarted(bookUuid, "", bookType)
}
