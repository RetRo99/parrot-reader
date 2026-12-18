package com.retro99.home.ui.navigation

import com.retro99.reader.ui.reader.ListenTrouble
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How a Listen request ended, for the telemetry of the open it carries. */
enum class ListenEnd { Cancelled, Displaced, DownloadFirst, Failed, Done }

/**
 * Home's Listen from the tap to the mini-player (QA-BUG-0860, 0901, 0910, round 4 of owner-decisions-1): the request,
 * the resume check, the timers and the signals of the hidden reader, with no screen in it, so each can be tested.
 *
 * The request exists from the tap on ([ListenPhase.Checking] covers the resume check), so Back and a tab switch
 * can always cancel it, and a check that is cancelled never starts anything. After the voice [started] it is normal
 * read aloud: leaving Home does not stop it, and no late signal of the hidden reader opens a reader.
 */
class ListenCoordinator(
    private val scope: CoroutineScope,
    /** The book the mini-player shows, null for none. */
    private val nowPlayingBook: Flow<String?>,
    /** Who asked for the voice that plays: the id of the Listen request whose hidden reader started it, null for anybody else (round 7). */
    private val playbackOwner: () -> Long? = { null },
    /**
     * The Listen request [id] left or was replaced: its voice stops when it is the one that plays, and a start it still makes is
     * refused. A Play of the user or another book's voice is never touched, since only the owner's voice is stopped.
     */
    private val revokePlayback: (Long) -> Unit = {},
    /** The Listen cannot go on out of sight: the visible reader opens, in listen mode. */
    private val showVisibleReader: (HomeDestination.Reader) -> Unit,
    private val ended: (ListenRequest, ListenEnd) -> Unit = { _, _ -> },
    /** The hidden reader's voice played for [ListenRequest] (never for one cancelled or failed first): its playing time counts as reading (QA-BUG-1021). */
    private val voicePlayed: (ListenRequest) -> Unit = {},
    /** Android's initial prepared narration may reach Home before the playback has an owner. */
    allowsUnownedMediaPreparation: Boolean = false,
) {
    val requests = ListenRequests(allowsUnownedMediaPreparation)
    private var checkJob: Job? = null
    private var lastResortJob: Job? = null
    private var settleJob: Job? = null

    /**
     * A Listen is asked for. [needsDownload] is the resume check (null: none); when it says the book must be downloaded
     * first, [onDownloadFirst] takes the user there and no voice starts. Null back: a second tap on the same book.
     */
    fun listen(
        destination: HomeDestination.Reader,
        needsDownload: (suspend () -> Boolean)? = null,
        onDownloadFirst: () -> Unit = {},
    ): ListenRequest? {
        val before = requests.current.value?.takeIf { it.isActive }
        val request = requests.begin(destination, checking = needsDownload != null) ?: return null
        dropJobs()
        if (before != null) {
            // One player: the voice the first one got going goes before the second starts (only its own: a Play of the user stays).
            revokePlayback(before.id)
            ended(before, ListenEnd.Displaced)
        }
        if (needsDownload == null) {
            armLastResort(request)
        } else {
            checkJob = scope.launch {
                val download = try {
                    needsDownload()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false // a check that fails opens the book as before, so Listen never looks dead
                }
                if (download) {
                    if (requests.done(request.id)) {
                        onDownloadFirst()
                        ended(request, ListenEnd.DownloadFirst)
                    }
                } else if (requests.checked(request.id)) {
                    armLastResort(request)
                }
            }
        }
        return request
    }

    /** The user left (Back, another tab or book) while nothing sounds yet: the request and its check end. The request, or null. */
    fun cancel(): ListenRequest? {
        val request = requests.cancel() ?: return null
        dropJobs()
        // Round 7: whatever the hidden reader already got going stops, and a start it still has in flight is refused. A voice the
        // user started meanwhile has no owner, so it stays.
        revokePlayback(request.id)
        ended(request, ListenEnd.Cancelled)
        return request
    }

    /** The hidden reader got the voice going; the request ends once the mini-player shows the book and a moment passed. */
    fun started(id: Long) {
        if (!requests.started(id)) {
            // The start landed after a cancel (the reader closed itself in the frame the user left): the voice goes, whenever it began.
            if (requests.startedAfterCancel(id)) revokePlayback(id)
            return
        }
        val request = requests.current.value ?: return
        voicePlayed(request)
        settleJob = scope.launch {
            val shown = withTimeoutOrNull(LISTEN_MINI_PLAYER_WAIT_MS) { nowPlayingBook.first { it == request.destination.bookUuid } }
            if (shown != null) {
                requests.playbackShown(id)
                delay(LISTEN_GRACE_MS)
            }
            // A voice the mini-player never showed has no reader to open late (round 4, item 3): the request just ends.
            if (requests.done(id)) ended(request, ListenEnd.Done)
        }
    }

    /**
     * The hidden reader cannot go on without the user, or failed, or nothing came in time: the visible reader opens at
     * once. Only for a request that has not got its voice into the mini-player yet.
     */
    fun trouble(id: Long, @Suppress("UNUSED_PARAMETER") trouble: ListenTrouble) {
        val request = requests.failed(id) ?: return
        dropJobs()
        revokePlayback(id)
        ended(request, ListenEnd.Failed)
        showVisibleReader(request.destination)
    }

    /** The now-playing book changed to [bookUuid], its voice belonging to [owner]: true when that is the voice this request's hidden reader asked for. */
    fun claimPlayback(bookUuid: String, owner: Long? = playbackOwner()): Boolean = requests.claimPlayback(bookUuid, owner)

    private fun armLastResort(request: ListenRequest) {
        lastResortJob = scope.launch {
            delay(LISTEN_LAST_RESORT_MS)
            if (requests.current.value?.let { it.id == request.id && it.phase == ListenPhase.Loading } == true) {
                trouble(request.id, ListenTrouble.Failed)
            }
        }
    }

    private fun dropJobs() {
        checkJob?.cancel()
        lastResortJob?.cancel()
        settleJob?.cancel()
    }
}

/**
 * A hidden Listen with no start signal by then opens the visible reader. A last resort: the signals come first.
 * Measured 2026-11-18 on the Fold 3 (slowest usable device): the voice started 1.55 to 1.59 s after the tap, three of
 * three; 10 s is six times that.
 */
internal const val LISTEN_LAST_RESORT_MS = 10_000L

/**
 * The voice started but the mini-player never showed the book: the request ends (no reader opens late). Longer than the
 * engine's own start timeout (30 s), because a cold neural voice warms up for tens of seconds on a slow device (emulator,
 * 2026-11-25) and ending the request sooner removes the hidden reader and cancels that start (QA-BUG-2501).
 */
internal const val LISTEN_MINI_PLAYER_WAIT_MS = 45_000L

/** The reader stays this long after the mini-player shows the book, so the voice is settled in it. */
internal const val LISTEN_GRACE_MS = 500L
