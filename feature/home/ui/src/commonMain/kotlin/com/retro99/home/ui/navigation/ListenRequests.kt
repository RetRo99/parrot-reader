package com.retro99.home.ui.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Where Home's Listen is: the resume check still runs ([Checking], no reader yet), its reader loads out of sight
 * ([Loading]), the voice is on its way ([Started]), or it ended.
 */
enum class ListenPhase { Checking, Loading, Started, Failed, Cancelled, Done }

/**
 * One tap of Home's Listen icon (QA-BUG-0860, QA-BUG-0901). [destination] is the open the visible reader would get;
 * [playbackSeen] is set once the playback it started reached the mini-player.
 */
data class ListenRequest(
    val id: Long,
    val destination: HomeDestination.Reader,
    val phase: ListenPhase = ListenPhase.Loading,
    val playbackSeen: Boolean = false,
    /** Home already accepted the initial prepared publication or an owned start. */
    val playbackClaimed: Boolean = false,
) {
    /** The request goes on: checking, loading, or started and waiting for the mini-player. */
    val isActive: Boolean get() = phase == ListenPhase.Checking || phase == ListenPhase.Loading || phase == ListenPhase.Started

    /** Nothing sounds yet, so Back cancels (the root Back handler is on) and the user can still leave. */
    val isLoading: Boolean get() = phase == ListenPhase.Checking || phase == ListenPhase.Loading

    /** The hidden reader exists from the end of the resume check until the request ends. */
    val hasReader: Boolean get() = phase == ListenPhase.Loading || phase == ListenPhase.Started
}

/**
 * The next request id. A request's id is the owner the engine keeps for its voice, and the engine (and its list of refused owners) lives as
 * long as the process while Home's view model is made again with the activity: ids that started again at 1 with each view model met the
 * refusal of a cancelled Listen of the one before (round 8, item 1). Main thread only, as every Listen call is: shortcut, not atomic.
 */
private var nextOwnerId = 1L

/**
 * The one owner of a Listen request. Pure: no clock, no screen. The cover against "a playing book opens its reader"
 * belongs to the playback this request's hidden reader asked for, told by the owner the engine keeps (round 7), so it can never
 * swallow another app's playback, a Play of the user or a later Listen of the same book.
 */
class ListenRequests(private val allowsUnownedMediaPreparation: Boolean = false) {
    private val state = MutableStateFlow<ListenRequest?>(null)
    val current: StateFlow<ListenRequest?> = state

    /**
     * A Listen is asked for. The same book while its request goes is a second tap: null, nothing new. Another book
     * cancels the one before. [checking]: the resume check still has to pass before the reader loads.
     */
    fun begin(destination: HomeDestination.Reader, checking: Boolean = false): ListenRequest? {
        val now = state.value
        if (now?.isActive == true) {
            if (now.destination.bookUuid == destination.bookUuid) return null
            state.value = now.copy(phase = ListenPhase.Cancelled)
        }
        return ListenRequest(
            nextOwnerId++, destination, if (checking) ListenPhase.Checking else ListenPhase.Loading,
        ).also { state.value = it }
    }

    /** The resume check passed: the hidden reader may load. */
    fun checked(id: Long): Boolean = move(id, from = setOf(ListenPhase.Checking), to = ListenPhase.Loading) != null

    /** The reader got the voice going. */
    fun started(id: Long): Boolean = move(id, from = setOf(ListenPhase.Loading), to = ListenPhase.Started) != null

    /** The reader's start signal landed after a cancel (the frame it closed itself in): true, for the same request. */
    fun startedAfterCancel(id: Long): Boolean = state.value?.let { it.id == id && it.phase == ListenPhase.Cancelled } == true

    /**
     * The reader cannot go on (the user must decide, or it failed): the request ends and says which one. A voice that
     * the mini-player already showed is normal read aloud (round 4, item 3): no signal of the hidden reader takes it back,
     * in whatever phase the request is when the playback was seen (round 5, item 3).
     */
    fun failed(id: Long): ListenRequest? {
        val now = state.value ?: return null
        if (now.id != id || now.playbackSeen) return null
        return move(id, from = ACTIVE, to = ListenPhase.Failed)
    }

    /** The mini-player shows this request's book. */
    fun playbackShown(id: Long) {
        val now = state.value ?: return
        if (now.id == id && now.isActive) state.value = now.copy(playbackSeen = true)
    }

    /**
     * The user left (Back, another tab or book, another Listen) while nothing sounds yet. Once the voice is on
     * its way it is not taken back: the request is [started] and finishes by itself.
     */
    fun cancel(): ListenRequest? =
        state.value?.let { move(it.id, from = setOf(ListenPhase.Checking, ListenPhase.Loading), to = ListenPhase.Cancelled) }

    fun done(id: Long): Boolean = move(id, from = ACTIVE, to = ListenPhase.Done) != null

    /** Keeps Home open for a real owned start or Android's first prepared narration publication. */
    fun claimPlayback(bookUuid: String, owner: Long? = null): Boolean {
        val now = state.value ?: return false
        if (now.destination.bookUuid != bookUuid || now.phase == ListenPhase.Failed || now.phase == ListenPhase.Cancelled) return false
        val prepared = allowsUnownedMediaPreparation && owner == null && !now.destination.isDeviceVoiceEbook() &&
            !now.playbackClaimed && now.phase == ListenPhase.Loading
        if (owner != now.id && !prepared) return false
        state.value = now.copy(playbackSeen = true, playbackClaimed = true)
        return true
    }

    private fun move(id: Long, from: Set<ListenPhase>, to: ListenPhase): ListenRequest? {
        val now = state.value ?: return null
        if (now.id != id || now.phase !in from) return null
        return now.copy(phase = to).also { state.value = it }
    }

    private companion object {
        val ACTIVE = setOf(ListenPhase.Checking, ListenPhase.Loading, ListenPhase.Started)
    }
}

private fun HomeDestination.Reader.isDeviceVoiceEbook() =
    listenWithDeviceVoice && bookType == com.retro99.books.domain.model.BookType.EBOOK
