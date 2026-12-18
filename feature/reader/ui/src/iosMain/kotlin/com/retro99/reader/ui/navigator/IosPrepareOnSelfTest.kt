@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.retro99.reader.ui.navigator

import kotlin.native.Platform

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.domain.usecase.SaveReaderSettingsUseCase
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import com.retro99.reader.ui.tts.IosPreviewPlayback
import com.retro99.reader.ui.tts.IosReadAloudPlatform
import com.retro99.reader.ui.tts.IosWordAudioSource
import com.retro99.reader.ui.tts.IosWordPlayer
import com.retro99.reader.ui.tts.PreparationPauseState
import com.retro99.reader.ui.tts.PreparedChapterId
import com.retro99.reader.ui.tts.PreparedChapterState
import com.retro99.reader.ui.tts.PreparedVoiceSettings
import com.retro99.reader.ui.tts.TtsAudioGenerator
import com.retro99.reader.ui.tts.TtsChapterAudioQueue
import com.retro99.reader.ui.tts.TtsChapterPreparationJob
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsModelManager
import com.retro99.reader.ui.tts.TtsPreparationJobIdentity
import com.retro99.reader.ui.tts.TtsPreparationJobOrigin
import com.retro99.reader.ui.tts.TtsPreparationRequest
import com.retro99.reader.ui.tts.TtsPreparationVoiceKind
import com.retro99.reader.ui.tts.TtsPreparedAudioEncoder
import com.retro99.reader.ui.tts.TtsPreparedAudioStore
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.neuralVoicePackage
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import org.koin.mp.KoinPlatform
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask

/**
 * Debug-only check behind `-ParrotPrepareOnSelfTest YES` (iOSApp.swift), R16.
 *
 * Puts the bundled sample EPUB where the reader's download keeps books, then, through the
 * app's own queue and system voice: prepares the shortest readable chapter until it is ready,
 * reads it aloud from that prepared audio, and queues a longer one, logging the preparation
 * and pause state, so leaving the app (simctl), coming back and a relaunch can be watched.
 * The book's server id is not Parrot Cloud's, so nothing is backed up.
 * `-ParrotPrepareOnPhase relaunch` only watches: the queue goes on by itself after a relaunch.
 */
object IosPrepareOnSelfTest {

    fun runIfRequested() {
        // QA-BUG-0280: a Release build never runs it, and its launch argument names leave the binary.
        if (!Platform.isDebugBinary) return
        if (!NSUserDefaults.standardUserDefaults.boolForKey("ParrotPrepareOnSelfTest")) return
        MainScope().launch {
            while (KoinPlatform.getKoinOrNull() == null) delay(200)
            runCatching { run() }.onFailure { error -> log("FAILED: $error") }
            log("phase done")
        }
    }

    private suspend fun run() {
        val koin = KoinPlatform.getKoin()
        val queue = koin.get<TtsChapterAudioQueue>()
        val job = koin.get<TtsChapterPreparationJob>()
        val pause = koin.get<PreparationPauseState>()
        val store = koin.get<TtsPreparedAudioStore>().store
        val watch = MainScope()
        watch.launch { pause.pause.collect { state -> log("pause $state") } }
        watch.launch { job.state.map(::summary).distinctUntilChanged().collect { line -> log("preparation $line") } }
        if (NSUserDefaults.standardUserDefaults.stringForKey("ParrotPrepareOnPhase") == "relaunch") return

        val bundled = NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub")
            ?: NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub", "sample-books")
            ?: return log("FAILED: no bundled sample EPUB")
        val ebooks = appSupport() / "ebooks"
        FileSystem.SYSTEM.createDirectories(ebooks)
        val cached = ebooks / "${BOOK_ID}_${BookType.EBOOK.value}.epub"
        if (!FileSystem.SYSTEM.exists(cached)) FileSystem.SYSTEM.copy(bundled.toPath(), cached)
        val text = EpubFileChapterText(cached.toString(), koin.get())
        val sizes = text.load().associateWith { href -> text.sentenceTexts(href).size }.filterValues { it >= 3 }
        val byLength = sizes.entries.sortedBy { it.value }.map { it.key }
        if (byLength.size < 2) return log("FAILED: fewer than two readable chapters")
        val chapterA = byLength.first()
        val chapterB = byLength[byLength.size / 2]
        log("chapter A $chapterA ${sizes[chapterA]} sentences; chapter B $chapterB ${sizes[chapterB]} sentences")

        val synthesizer = koin.get<TtsSynthesizer>()
        // An English system voice for the English sample book; the best one the simulator has.
        val voice = synthesizer.availableVoices()
            .filter { it.id.neuralVoicePackage() == null && !it.needsDownload && it.locale.startsWith("en") }
            .maxByOrNull { it.quality }
            ?: return log("FAILED: no English system voice")
        val settings = koin.get<GetReaderSettingsUseCase>()().first()
        koin.get<SaveReaderSettingsUseCase>()(settings.copy(ttsVoiceId = voice.id, ttsRate = 1f, ttsPitch = 1f))
        val model = runCatching { synthesizer.activeModelVersion(voice.id) }.getOrNull()
        val voiceSettings = PreparedVoiceSettings(voice.id, model, 1f, 1f)
        log("system voice ${voice.id} model=$model")

        log("encoder bound=${koin.getOrNull<TtsPreparedAudioEncoder>() != null}")
        val probeWav = platform.Foundation.NSTemporaryDirectory().toPath() / "prepare-on-probe.wav"
        val probe = synthesizer.synthesize(text.sentenceTexts(chapterA).first(), voice.id, 1f, 1f, probeWav, language = null)
        log("probe synthesis ${probe.status} ${probe.file?.name} ${probe.error}")
        (probe.file ?: probeWav.takeIf { FileSystem.SYSTEM.exists(it) })?.let { wav ->
            val m4a = (wav.parent!! / "probe.m4a").also(FileSystem.SYSTEM::delete) // the encoder never overwrites
            log("probe encode ${koin.getOrNull<TtsPreparedAudioEncoder>()?.encode(wav, m4a)}")
        }

        val idA = PreparedChapterId(BOOK_ID, SERVER_ID, chapterA)
        val idB = PreparedChapterId(BOOK_ID, SERVER_ID, chapterB)
        queue.clear()
        store.delete(idA)
        store.delete(idB)
        log("request A ${queue.request(request(chapterA, voice.id, model))}")
        val ready = withTimeoutOrNull(READY_TIMEOUT_MS) {
            while (store.state(idA, voiceSettings) !is PreparedChapterState.Ready) delay(1_000)
        }
        log("A state ${store.state(idA, voiceSettings)}")
        if (ready == null) return log("FAILED: A not ready in time")

        playFromPrepared(chapterA, text)

        log("request B ${queue.request(request(chapterB, voice.id, model))}")
        log("B queued: leave the app now to see it pause")
    }

    /** Reads chapter A aloud for a while through the shared controller and counts where audio came from. */
    private suspend fun playFromPrepared(chapter: String, text: EpubFileChapterText) {
        val koin = KoinPlatform.getKoin()
        val synthesizer = koin.get<TtsSynthesizer>()
        val generator = koin.get<TtsAudioGenerator>()
        val source = IosPreparedPlaybackSelfTest.LoggingSource(generator)
        val engine = TtsReadAloudEngine(
            synthesizer = synthesizer,
            audioGenerator = source,
            mediaSession = koin.get(),
            playerProvider = koin.get(),
        )
        val stateHolder = koin.get<TtsVoicePreparationStateHolder>()
        val book = IosPreparedPlaybackSelfTest.SelfTestBook(text, listOf(chapter))
        val controller = ReadAloudController(
            analytics = koin.get(),
            book = ReadAloudBook(BOOK_ID, SERVER_ID, BookType.EBOOK, title = { "Self-test" }, cover = { null }),
            bookController = book,
            engine = engine,
            synthesizer = synthesizer,
            voicePacks = koin.get<TtsModelManager>(),
            platform = IosReadAloudPlatform(synthesizer, stateHolder, koin.get<TtsModelManager>()::availableBytes),
            preparationStateHolder = stateHolder,
            previewPlayer = IosPreviewPlayback(synthesizer),
            wordAudioSource = IosWordAudioSource(generator, engine),
            wordPlayer = IosWordPlayer(),
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = koin.get(),
            getReaderSettingsUseCase = koin.get(),
        )
        val scope = MainScope()
        ReaderSyncCoordinator(book).startNarration(scope, controller)
        log("play A enableSentencePlayback=${controller.enableSentencePlayback()}")
        controller.togglePlayback()
        delay(PLAY_MS)
        log("played A: from the prepared store ${source.fromPreparedStore} of ${source.live} sentences played, isPlaying=${engine.isPlaying.value}")
        controller.close()
        engine.close()
        scope.coroutineContext[Job]?.cancel()
    }

    private fun request(href: String, voiceId: String, model: String?) = TtsPreparationRequest(
        identity = TtsPreparationJobIdentity(BOOK_ID, SERVER_ID, href, voiceId, model, 100, 100),
        chapterTitle = "Self-test",
        voiceKind = TtsPreparationVoiceKind.SYSTEM,
        startSentenceIndex = 0,
        origin = TtsPreparationJobOrigin.MANUAL,
    )

    private fun summary(state: TtsChapterPreparationState): String = when (state) {
        is TtsChapterPreparationState.Running -> "running ${state.chapterHref} ${state.done / 5 * 5}/${state.total}"
        else -> state.toString().take(120)
    }

    private fun appSupport(): Path =
        (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String).toPath()

    private fun log(message: String) = println("PrepareOnSelfTest: $message")

    private const val BOOK_ID = "self-test-prepare-on"
    // Not Parrot Cloud's: a catalogue book's chapters have no cloud identity, so nothing uploads.
    private const val SERVER_ID = "self-test-server"
    private const val READY_TIMEOUT_MS = 10 * 60 * 1_000L
    private const val PLAY_MS = 20_000L
}
