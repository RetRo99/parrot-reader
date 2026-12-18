package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.ListeningSource
import com.retro99.reader.ui.playback.MediaPlaybackController
import kotlinx.coroutines.flow.Flow
import org.koin.core.annotation.Single

@Single(binds = [ReadAloudMediaSession::class])
class AndroidReadAloudMediaSession(private val controller: MediaPlaybackController) : ReadAloudMediaSession {
    override val nextSentenceRequests: Flow<Unit> get() = controller.nextTtsSentenceRequest
    override val previousSentenceRequests: Flow<Unit> get() = controller.previousTtsSentenceRequest
    override val chapterPositionRequests: Flow<Long> get() = controller.ttsChapterPositionRequest
    override val stopRequests: Flow<Unit> get() = controller.ttsStopRequest

    override fun prepare(bookTitle: String, chapterTitle: String?, coverArtwork: ByteArray?) =
        controller.prepareForTtsPlayback(bookTitle = bookTitle, chapterTitle = chapterTitle, coverArtwork = coverArtwork)

    override fun updateTimeline(chapterTimeline: TtsChapterTimeline, sentenceIndex: Int) =
        controller.updateTtsChapterTimeline(chapterTimeline = chapterTimeline, sentenceIndex = sentenceIndex)

    override fun setPlayingBook(serverId: String, bookUuid: String, bookType: BookType, bookTitle: String?) =
        controller.setCurrentPlayingBook(
            serverId = serverId, bookUuid = bookUuid, bookType = bookType, bookTitle = bookTitle, source = ListeningSource.ReadAloud,
        )

    override fun stop() = controller.stop()

    override fun updateSessionState(running: Boolean, audible: Boolean, holdsSentence: Boolean) =
        controller.updateTtsSessionState(running = running, audible = audible, holdsSentence = holdsSentence)
}
