package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A book whose read aloud ended because the reader closed, and the voice that was reading it. */
data class StoppedListening(
    val serverId: String,
    val bookUuid: String,
    val bookType: BookType,
    val bookTitle: String,
    val source: ListenSource,
)

/**
 * When leaving the reader ends playback, the Library says "Listening stopped" for that book,
 * and Resume opens it listening again.
 */
object ListeningStopped {
    private val held = MutableStateFlow<StoppedListening?>(null)
    val book: StateFlow<StoppedListening?> = held.asStateFlow()

    private var noticeShown = false

    internal fun readerClosing(listeningEnds: Boolean, wasListening: Boolean, book: StoppedListening) {
        if (listeningEnds && wasListening) {
            noticeShown = false
            held.value = book
        }
    }

    /** True once per stop: the caller shows the notice. A page that leaves and returns gets false. */
    fun claimNotice(): Boolean = (!noticeShown).also { noticeShown = true }

    /** Sign-out and a profile switch forget the entry. */
    fun clear() {
        held.value = null
    }

    fun isHeld(bookUuid: String): Boolean = held.value?.bookUuid == bookUuid

    /** Any book opening forgets the entry; only the same book gets it back, so Resume plays once. */
    fun take(bookUuid: String): StoppedListening? =
        held.value.also { held.value = null }?.takeIf { it.bookUuid == bookUuid }
}

/** Whether a reader opened to listen can start [source] now: its saved place is open and the voice is there. */
internal fun canStartListeningOnOpen(source: ListenSource, state: ReaderViewState): Boolean =
    state.linkedResumeOffer == null && state.positionConflict == null && when (source) {
        ListenSource.NARRATION -> state.isAudioPlayerReady
        ListenSource.DEVICE_VOICE -> state.currentPosition != null && (state.isTtsReadAloud || state.ttsVoices.isNotEmpty())
    }
