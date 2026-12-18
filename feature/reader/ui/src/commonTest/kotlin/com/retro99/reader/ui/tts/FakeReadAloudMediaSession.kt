package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/** The lock screen for engine tests: requests go in, what the engine showed is recorded. */
open class FakeReadAloudMediaSession : ReadAloudMediaSession {
    override val nextSentenceRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val previousSentenceRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val chapterPositionRequests = MutableSharedFlow<Long>(extraBufferCapacity = 1)

    var stops = 0
        private set
    var lastSentenceIndex: Int? = null
        private set

    private val ownStopRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Open so an Android host test can feed it the real controller's stop requests. */
    override val stopRequests: Flow<Unit> get() = ownStopRequests

    fun requestStop() = ownStopRequests.tryEmit(Unit)

    fun requestNextSentence() = nextSentenceRequests.tryEmit(Unit)

    fun requestPreviousSentence() = previousSentenceRequests.tryEmit(Unit)

    fun requestChapterPosition(positionMs: Long) = chapterPositionRequests.tryEmit(positionMs)

    /** Every chapter title the engine put on the media card, in order. */
    val prepared = mutableListOf<String?>()

    override fun prepare(bookTitle: String, chapterTitle: String?, coverArtwork: ByteArray?) {
        prepared += chapterTitle
    }

    var lastTimeline: TtsChapterTimeline? = null
        private set

    override fun updateTimeline(chapterTimeline: TtsChapterTimeline, sentenceIndex: Int) {
        lastTimeline = chapterTimeline
        lastSentenceIndex = sentenceIndex
    }

    override fun setPlayingBook(serverId: String, bookUuid: String, bookType: BookType, bookTitle: String?) = Unit

    override fun stop() {
        stops++
    }

    /** running, audible, holds sentence, as last sent. */
    var lastSessionState: Triple<Boolean, Boolean, Boolean>? = null
        private set

    override fun updateSessionState(running: Boolean, audible: Boolean, holdsSentence: Boolean) {
        lastSessionState = Triple(running, audible, holdsSentence)
    }
}
