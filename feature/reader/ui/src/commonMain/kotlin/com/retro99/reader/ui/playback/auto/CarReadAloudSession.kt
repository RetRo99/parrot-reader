package com.retro99.reader.ui.playback.auto

import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.navigator.ChapterTextSource
import com.retro99.reader.ui.navigator.ReadAloudBook
import com.retro99.reader.ui.navigator.ReadAloudClosedReaderKeeper
import com.retro99.reader.ui.navigator.ReadAloudController
import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import com.retro99.reader.ui.navigator.readAloudChapterTitles
import com.retro99.reader.ui.tts.TtsPlaybackInfo
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

/** Prepared without touching the service player. All transport calls run on the player's main thread. */
class CarReadAloudSession internal constructor(
    private val engine: TtsReadAloudEngine,
    private val book: ReadAloudBook,
    val bookTitle: String,
    val coverArtwork: ByteArray?,
    private val toc: List<TocItemUiModel>,
    private val source: ChapterTextSource,
    private val initial: CarReadAloudChapter,
    private val voiceId: String,
    private val rate: Float,
    private val pitch: Float,
    private val saveProgress: (ReadAloudSentencePlace, Int, Double, String?) -> Unit,
    private val closePublication: () -> Unit,
) : AutoCloseable {
    private val order = source.chapterHrefs()
    private var chapter = initial
    private var info = playbackInfo(initial)
    private var keeper: Job? = null
    private var closed = false
    val chapterTitle: String? get() = info.chapterTitleAt(chapter.index)
    val ownsEngine: Boolean get() = !closed && engine.playbackInfo === info

    private fun playbackInfo(current: CarReadAloudChapter): TtsPlaybackInfo {
        val titles = readAloudChapterTitles(toc, order, current.href, current.sentences, null, null)
        return TtsPlaybackInfo(
            serverId = book.serverId, bookUuid = book.bookUuid, bookType = book.bookType,
            bookTitle = bookTitle, chapterTitle = titles.firstOrNull(), coverArtwork = coverArtwork,
            chapterHref = current.href, sentenceChapterTitles = titles, isLastChapter = order.lastOrNull() == current.href,
            bookLanguage = book.language, offlineVoicesOnly = true,
        )
    }

    private fun savePlace(place: ReadAloudSentencePlace) {
        book.saveSentencePlace(place)
        val spineIndex = order.indexOf(place.href)
        if (spineIndex < 0 || place.href != chapter.href) return
        val index = chapter.sentences.indexOfFirst { it.elementId == place.elementId }.coerceAtLeast(0)
        saveProgress(place, spineIndex, sentenceProgression(chapter.sentences, index), info.chapterTitleAt(index))
    }

    suspend fun play(): Boolean {
        if (closed) return false
        if (keeper != null && ownsEngine && (engine.currentSentence.value != null || engine.isHandingOver)) {
            engine.resume()
            return true
        }
        // A phone start may have replaced this pending car request.
        if (keeper != null && !ownsEngine) return false
        engine.takePlayback(null)
        // The dashboard chose the book's text. A phone session may have been translating another book.
        engine.translationAudio?.clear()
        engine.translationAudio = null
        engine.translationOnly = false
        val started = try {
            startChapter(chapter, handOver = false)
        } catch (cancelled: CancellationException) {
            if (ownsEngine) engine.pauseAbandoningStart()
            throw cancelled
        }
        if (!started || !ownsEngine) return false
        if (keeper?.isActive != true) {
            val reader = ReadAloudClosedReaderKeeper(
                engine = engine, bookUuid = book.bookUuid, chapterHrefs = order,
                chapterSentences = source::readAloudSentences, savePlace = ::savePlace,
                playChapter = { href, sentences ->
                    if (ownsEngine) startChapter(CarReadAloudChapter(href, sentences, 0), handOver = true)
                },
                leftLibrary = book.leftLibrary, clearPlace = book.clearSentencePlace,
            )
            keeper = ReadAloudController.keepScreenless(reader)
        }
        return true
    }

    private suspend fun startChapter(next: CarReadAloudChapter, handOver: Boolean): Boolean {
        chapter = next
        info = playbackInfo(next)
        engine.setPlaybackInfo(info)
        engine.setSentences(next.sentences)
        val chapterRate = if (handOver) engine.sessionRate else rate
        return engine.playFrom(next.index, voiceId, chapterRate, pitch, showPlaybackNotification = true, handOver = handOver)
    }

    fun pause() {
        if (ownsEngine) engine.pause()
    }

    override fun close() {
        if (closed) return
        closed = true
        val keeping = keeper
        if (keeping != null) ReadAloudController.releaseScreenless(keeping)
        engine.releaseCarPlayback(info)
        // The keeper may still be reading a chapter's resource on IO.
        if (keeping == null) closePublication() else keeping.invokeOnCompletion { closePublication() }
    }
}
