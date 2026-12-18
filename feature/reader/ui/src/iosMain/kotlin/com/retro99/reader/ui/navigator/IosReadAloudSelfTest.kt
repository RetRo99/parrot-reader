@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.retro99.reader.ui.navigator

import kotlin.native.Platform

import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.EpubSpineReader
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import com.retro99.reader.ui.tts.IosPreviewPlayback
import com.retro99.reader.ui.tts.IosReadAloudPlatform
import com.retro99.reader.ui.tts.IosWordAudioSource
import com.retro99.reader.ui.tts.IosWordPlayer
import com.retro99.reader.ui.tts.TtsAudioGenerator
import com.retro99.reader.ui.tts.TtsModelManager
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.mp.KoinPlatform
import platform.Foundation.NSBundle
import platform.Foundation.NSUserDefaults

/**
 * Debug-only check behind the `-ParrotReadAloudSelfTest YES` launch argument (iOSApp.swift):
 * the whole iPhone read-aloud chain from Koin (router, system voice, R3's player, the media
 * session and mini player) on the bundled sample EPUB, read through [EpubFileChapterText].
 * Only the Readium page is replaced by a logging [BookController] that keeps the first three
 * sentences of each chapter, so a chapter end comes quickly. It logs sentences, highlights,
 * a rate change, the chapter advance, leaving the reader (read aloud goes on, as on
 * Android) and the stop from the mini player.
 */
object IosReadAloudSelfTest {

    fun runIfRequested() {
        // QA-BUG-0280: a Release build never runs it, and its launch argument names leave the binary.
        if (!Platform.isDebugBinary) return
        if (!NSUserDefaults.standardUserDefaults.boolForKey("ParrotReadAloudSelfTest")) return
        MainScope().launch {
            while (KoinPlatform.getKoinOrNull() == null) delay(200)
            run()
        }
    }

    private suspend fun run() {
        val path = NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub")
            ?: NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub", "sample-books")
            ?: return log("FAILED: no bundled sample EPUB")
        val koin = KoinPlatform.getKoin()
        val text = EpubFileChapterText(path, koin.get<EpubSpineReader>())
        val hrefs = text.load()
        log("spine ${hrefs.size} chapters")
        val readable = hrefs.filter { href -> text.sentenceTexts(href).size >= SENTENCES_PER_CHAPTER }
        if (readable.size < 2) return log("FAILED: fewer than two readable chapters")
        val book = SelfTestBook(text, readable)
        val engine = koin.get<TtsReadAloudEngine>()
        val synthesizer = koin.get<TtsSynthesizer>()
        val stateHolder = koin.get<TtsVoicePreparationStateHolder>()
        val miniPlayer = koin.get<IosNowPlayingProvider>()
        val controller = ReadAloudController(
            analytics = koin.get(),
            book = ReadAloudBook("self-test", "self-test-server", BookType.EBOOK, title = { "Pride and Prejudice" }, cover = { null }),
            bookController = book,
            engine = engine,
            synthesizer = synthesizer,
            voicePacks = koin.get<TtsModelManager>(),
            platform = IosReadAloudPlatform(synthesizer, stateHolder, koin.get<TtsModelManager>()::availableBytes),
            preparationStateHolder = stateHolder,
            previewPlayer = IosPreviewPlayback(synthesizer),
            wordAudioSource = IosWordAudioSource(koin.get<TtsAudioGenerator>(), engine),
            wordPlayer = IosWordPlayer(),
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = koin.get(),
            getReaderSettingsUseCase = koin.get(),
        )
        val scope = MainScope()
        ReaderSyncCoordinator(book).startNarration(scope, controller)
        scope.launch { engine.currentSentence.filterNotNull().collect { s -> log("sentence ${s.index} ${s.elementId}") } }
        scope.launch { controller.chapterCompleted.collect { href -> log("chapter completed $href") } }
        scope.launch { controller.isPlaying.collect { playing -> log("isPlaying=$playing") } }

        log("start in ${readable.first()}; voices ${synthesizer.availableVoices().size}")
        log("enableSentencePlayback=${controller.enableSentencePlayback()}")
        controller.togglePlayback()

        engine.currentSentence.first { s -> s?.index == 1 }
        log("rate -> 1.5")
        controller.setRate(1.5f)

        val reached = withTimeoutOrNull(120_000) {
            engine.currentSentence.first { s -> s?.elementId?.startsWith(readable[1]) == true && s.index == 1 }
        }
        log(if (reached == null) "FAILED: no chapter advance" else "advanced to ${readable[1]}")
        log("miniPlayer info=${miniPlayer.nowPlayingInfo.value} isPlaying=${miniPlayer.isPlaying.value}")

        log("leaving the reader")
        controller.close()
        delay(1_000)
        // As on Android, leaving the reader keeps read aloud going; the mini player stops it.
        log("after leave: sessionRunning=${engine.isSessionRunning.value} miniPlayer info=${miniPlayer.nowPlayingInfo.value}")
        log("mini player stop")
        miniPlayer.stop()
        delay(1_000)
        log("after stop: sessionRunning=${engine.isSessionRunning.value} miniPlayer info=${miniPlayer.nowPlayingInfo.value} isPlaying=${miniPlayer.isPlaying.value}")
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        log("done")
    }

    private fun log(message: String) = println("ReadAloudSelfTest: $message")

    private const val SENTENCES_PER_CHAPTER = 3

    internal class SelfTestBook(
        private val text: EpubFileChapterText,
        private val chapters: List<String>,
    ) : BookController {
        override val hasMediaOverlays = false
        override val currentLocator = MutableStateFlow(locator(chapters.first()))
        override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> = MutableSharedFlow()

        override suspend fun getChapterSentences(): List<TtsSentence> {
            val href = currentLocator.value.href
            return text.sentenceTexts(href).take(SENTENCES_PER_CHAPTER).mapIndexed { index, sentence ->
                TtsSentence(index = index, elementId = "$href#$index", text = sentence)
            }
        }

        override suspend fun readingOrderHrefs() = chapters
        override suspend fun hasReadableContent() = true
        override fun goToChapter(href: String) {
            log("goToChapter $href")
            currentLocator.value = locator(href)
        }

        override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) =
            log("highlight ${locator.fragments} durationMs=$sentenceDurationMs")

        override suspend fun clearSentenceHighlight() = log("highlight cleared")
        override fun goToNextPage() = Unit
        override fun goToPreviousPage() = Unit
        override fun goToLocator(locator: LocatorState) = Unit
        override fun setSettings(settings: ReaderSettingsUiModel) = Unit
        override fun goToPosition(position: PositionUiModel) = Unit
        override suspend fun checkSentenceVisibility(elementId: String) = SentenceVisibilityResult.FULLY_VISIBLE
        override suspend fun getChapterPageInfo(): ChapterInfo? = null
        override suspend fun getVisibleSentenceId(): String? = null
        override fun close() = Unit

        private fun locator(href: String) =
            LocatorState(href, "application/xhtml+xml", null, null, null, null, null)
    }
}
