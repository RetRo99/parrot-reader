package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The lock screen and media notification as read aloud sees them: what is playing, the
 * chapter timeline, and the next/previous sentence and seek requests that come back.
 * Android delegates to its media session; iPhone shows Now Playing.
 */
interface ReadAloudMediaSession {
    val nextSentenceRequests: Flow<Unit>
    val previousSentenceRequests: Flow<Unit>

    /** A seek on the lock screen's chapter timeline, in milliseconds. */
    val chapterPositionRequests: Flow<Long>

    /** A Stop from the media session (headset, Bluetooth, media key): it ends read aloud as the in-app Stop does (QA-BUG-1192). */
    val stopRequests: Flow<Unit> get() = emptyFlow()

    fun prepare(bookTitle: String, chapterTitle: String?, coverArtwork: ByteArray?)

    fun updateTimeline(chapterTimeline: TtsChapterTimeline, sentenceIndex: Int)

    fun setPlayingBook(serverId: String, bookUuid: String, bookType: BookType, bookTitle: String?)

    fun stop()

    /**
     * Where the session is, so the platform session can say the same as the app: [running]
     * from an accepted start until pause or stop, waits included; [audible] while audio
     * sounds; [holdsSentence] while there is a place to resume (D2, D3).
     */
    fun updateSessionState(running: Boolean, audible: Boolean, holdsSentence: Boolean) = Unit
}
