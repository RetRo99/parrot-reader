@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.retro99.reader.ui.navigator

import kotlin.native.Platform

import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.EpubSpineReader
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import com.retro99.reader.ui.tts.IosPreviewPlayback
import com.retro99.reader.ui.tts.IosReadAloudPlatform
import com.retro99.reader.ui.tts.IosWordAudioSource
import com.retro99.reader.ui.tts.IosWordPlayer
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsAudioGenerator
import com.retro99.reader.ui.tts.TtsModelDirectory
import com.retro99.reader.ui.tts.TtsModelManager
import com.retro99.reader.ui.tts.TtsModelStore
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSynthesisStatus
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoicePreparationState
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import org.koin.mp.KoinPlatform
import platform.Foundation.NSBundle
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDefaults

/**
 * Debug-only check behind `-ParrotVoicePackSelfTest YES` (iOSApp.swift), with `-ParrotPackHost`
 * pointing at a pack host on this Mac. From no pack it downloads Kokoro through the app's own
 * path (ReadAloudController → IosReadAloudPlatform → the router → TtsModelManager), checks the
 * backup flag, reads the first sentences of the bundled sample EPUB with Heart through the
 * router, then deletes the pack and checks its folder is gone. Logs "VoicePackSelfTest: ...".
 */
object IosVoicePackSelfTest {

    fun runIfRequested() {
        // QA-BUG-0280: a Release build never runs it, and its launch argument names leave the binary.
        if (!Platform.isDebugBinary) return
        if (!NSUserDefaults.standardUserDefaults.boolForKey("ParrotVoicePackSelfTest")) return
        MainScope().launch {
            while (KoinPlatform.getKoinOrNull() == null) delay(200)
            try {
                run()
            } catch (error: Exception) {
                log("FAILED: $error")
            }
        }
    }

    private suspend fun run() {
        val koin = KoinPlatform.getKoin()
        val manager = koin.get<TtsModelManager>()
        val packRoot = koin.get<TtsModelDirectory>().path / TtsModelStore.MODELS_DIR_NAME
        log("pack host ${TtsModelManager.debugPackHost ?: "live release"}; root $packRoot")
        if (manager.isKokoroModelDownloaded()) {
            log("a pack was already here; deleting it first: ${manager.deleteKokoroModel()}")
        }
        log("start: downloaded=${manager.isKokoroModelDownloaded()} free=${manager.availableBytes()}")

        val path = NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub")
            ?: NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub", "sample-books")
            ?: return log("FAILED: no bundled sample EPUB")
        val text = EpubFileChapterText(path, koin.get<EpubSpineReader>())
        val readable = text.load().filter { href -> text.sentenceTexts(href).size >= 3 }
        if (readable.size < 2) return log("FAILED: fewer than two readable chapters")
        val book = IosReadAloudSelfTest.SelfTestBook(text, readable)
        val engine = koin.get<TtsReadAloudEngine>()
        val synthesizer = koin.get<TtsSynthesizer>()
        val stateHolder = koin.get<TtsVoicePreparationStateHolder>()
        val controller = ReadAloudController(
            analytics = koin.get(),
            book = ReadAloudBook("voice-pack-self-test", "self-test-server", BookType.EBOOK, title = { "Pride and Prejudice" }, cover = { null }),
            bookController = book,
            engine = engine,
            synthesizer = synthesizer,
            voicePacks = manager,
            platform = IosReadAloudPlatform(synthesizer, stateHolder, manager::availableBytes),
            preparationStateHolder = stateHolder,
            previewPlayer = IosPreviewPlayback(synthesizer),
            wordAudioSource = IosWordAudioSource(koin.get<TtsAudioGenerator>(), engine),
            wordPlayer = IosWordPlayer(),
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = koin.get(),
            getReaderSettingsUseCase = koin.get(),
        )
        val heart = controller.availableVoices().firstOrNull { voice -> voice.id == HEART }
            ?: return log("FAILED: Heart is not in the voice list")
        log("Heart needsDownload=${heart.needsDownload} size=${heart.downloadSizeBytes}")

        // 1. Download through the app's path, logging each state change once.
        val scope = MainScope()
        scope.launch {
            var last = ""
            stateHolder.state.collect { state ->
                // Running repeats with every progress step; log each kind of state once in a row.
                val line = if (state is TtsVoicePreparationState.Running) {
                    "Running ${state.voicePackage} ${state.progress::class.simpleName}"
                } else {
                    state.toString()
                }
                if (line != last) log("state $line").also { last = line }
            }
        }
        var lastPercent = -10
        val downloaded = controller.prepareVoice(HEART, updateToLatest = false) { progress ->
            val percent = (progress as? TtsPreparationProgress.Downloading)?.percentage ?: return@prepareVoice
            if (percent >= lastPercent + 10) log("progress $percent%").also { lastPercent = percent }
        }
        log("download result=$downloaded downloaded=${manager.isKokoroModelDownloaded()} version=${manager.activeKokoroVersion()}")
        if (!downloaded) return log("FAILED: download")

        // 2. The pack root is kept out of iCloud backup.
        log("backup excluded=${isExcludedFromBackup(packRoot.toString())}")

        // 3. Heart reads the first sentences through the router.
        controller.selectVoice(HEART)
        ReaderSyncCoordinator(book).startNarration(scope, controller)
        scope.launch { engine.currentSentence.filterNotNull().collect { s -> log("sentence ${s.index} ${s.elementId}") } }
        log("enableSentencePlayback=${controller.enableSentencePlayback()}")
        controller.togglePlayback()
        val chapterDone = withTimeoutOrNull(180_000) { controller.chapterCompleted.first() }
        log(if (chapterDone == null) "FAILED: no chapter end with Heart" else "read with Heart to the end of $chapterDone")
        controller.stop()
        controller.close()
        delay(1_000)

        // 4. Delete removes the version folder.
        val versionDir = packRoot / TtsModelStore.KOKORO_MODEL_ID
        val deleted = controller.deleteNeuralVoicePackage(NeuralVoicePackage.KOKORO)
        log("delete result=$deleted folderExists=${FileSystem.SYSTEM.exists(versionDir)} downloaded=${manager.isKokoroModelDownloaded()}")
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        log("done")
    }

    private fun log(message: String) = println("VoicePackSelfTest: $message")

    private const val HEART = "kokoro:3"
}

internal fun isExcludedFromBackup(path: String): Boolean? =
    (NSURL.fileURLWithPath(path).resourceValuesForKeys(listOf(NSURLIsExcludedFromBackupKey), null)
        ?.get(NSURLIsExcludedFromBackupKey) as? NSNumber)?.boolValue

/**
 * Debug-only check behind `-ParrotSupertonicPackSelfTest YES` (iOSApp.swift), R10: accepts the
 * Supertonic terms (DEBUG only), downloads the pack from the live manifest (or `-ParrotPackHost`)
 * through the app's path (ReadAloudController → IosReadAloudPlatform → the router →
 * TtsModelManager), checks the backup flag, speaks two sentences through the router and logs
 * sample rate, duration and peak, then deletes the pack and checks its folder is gone.
 * Logs "SupertonicPackSelfTest: ...".
 */
object IosSupertonicPackSelfTest {

    fun runIfRequested() {
        // QA-BUG-0280: a Release build never runs it, and its launch argument names leave the binary.
        if (!Platform.isDebugBinary) return
        if (!NSUserDefaults.standardUserDefaults.boolForKey("ParrotSupertonicPackSelfTest")) return
        MainScope().launch {
            while (KoinPlatform.getKoinOrNull() == null) delay(200)
            try {
                run()
            } catch (error: Exception) {
                log("FAILED: $error")
            }
        }
    }

    private suspend fun run() {
        val koin = KoinPlatform.getKoin()
        val manager = koin.get<TtsModelManager>()
        val packRoot = koin.get<TtsModelDirectory>().path / TtsModelStore.MODELS_DIR_NAME
        val terms = koin.get<SupertonicTermsStore>()
        val synthesizer = koin.get<TtsSynthesizer>()
        log("pack host ${TtsModelManager.debugPackHost ?: "live release"}; root $packRoot")
        if (manager.isSupertonicModelDownloaded()) {
            log("a pack was already here; deleting it first: ${manager.deleteSupertonicModel()}")
        }

        // 0. The gate: before the terms, preparing refuses and downloads nothing.
        log("terms accepted=${terms.hasAcceptedCurrentTerms()}")
        if (!terms.hasAcceptedCurrentTerms()) {
            val refused = !synthesizer.prepareVoice(VOICE, updateToLatest = false) {}
            log("gate: prepare refused=$refused downloaded=${manager.isSupertonicModelDownloaded()}")
        }
        terms.acceptCurrentTerms()
        log("terms accepted (debug self-test)=${terms.hasAcceptedCurrentTerms()}")
        manager.refreshManifestIfStale()
        log("start: downloaded=${manager.isSupertonicModelDownloaded()} free=${manager.availableBytes()}")

        val path = NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub")
            ?: NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub", "sample-books")
            ?: return log("FAILED: no bundled sample EPUB")
        val text = EpubFileChapterText(path, koin.get<EpubSpineReader>())
        val stateHolder = koin.get<TtsVoicePreparationStateHolder>()
        val engine = koin.get<TtsReadAloudEngine>()
        val controller = ReadAloudController(
            analytics = koin.get(),
            book = ReadAloudBook("supertonic-pack-self-test", "self-test-server", BookType.EBOOK, title = { "Pride and Prejudice" }, cover = { null }),
            bookController = IosReadAloudSelfTest.SelfTestBook(text, text.load()),
            engine = engine,
            synthesizer = synthesizer,
            voicePacks = manager,
            platform = IosReadAloudPlatform(synthesizer, stateHolder, manager::availableBytes),
            preparationStateHolder = stateHolder,
            previewPlayer = IosPreviewPlayback(synthesizer),
            wordAudioSource = IosWordAudioSource(koin.get<TtsAudioGenerator>(), engine),
            wordPlayer = IosWordPlayer(),
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = terms,
            getReaderSettingsUseCase = koin.get(),
        )
        val voice = controller.availableVoices().firstOrNull { candidate -> candidate.id == VOICE }
            ?: return log("FAILED: $VOICE is not in the voice list")
        log("$VOICE needsDownload=${voice.needsDownload} size=${voice.downloadSizeBytes}")

        // 1. Download through the app's path.
        var lastPercent = -10
        val downloaded = controller.prepareVoice(VOICE, updateToLatest = false) { progress ->
            val percent = (progress as? TtsPreparationProgress.Downloading)?.percentage ?: return@prepareVoice
            if (percent >= lastPercent + 10) log("progress $percent%").also { lastPercent = percent }
        }
        log("download result=$downloaded downloaded=${manager.isSupertonicModelDownloaded()} version=${manager.activeSupertonicVersion()}")
        if (!downloaded) return log("FAILED: download")

        // 2. The pack root is kept out of iCloud backup.
        log("backup excluded=${isExcludedFromBackup(packRoot.toString())}")

        // 3. Two sentences through the router.
        val out = koin.get<TtsModelDirectory>().path / "supertonic-self-test.wav"
        for (sentence in SENTENCES) {
            val result = synthesizer.synthesize(sentence, VOICE, 1f, 1f, out, language = null)
            if (result.status != TtsSynthesisStatus.SUCCESS) return log("FAILED: synthesis ${result.status} ${result.error}")
            log("synthesis ${wavSummary(FileSystem.SYSTEM.read(out) { readByteArray() })}")
        }
        FileSystem.SYSTEM.delete(out, mustExist = false)

        // 4. Delete removes the pack folder.
        val packDir = packRoot / TtsModelStore.SUPERTONIC_MODEL_ID
        val deleted = controller.deleteNeuralVoicePackage(NeuralVoicePackage.SUPERTONIC)
        log("delete result=$deleted folderExists=${FileSystem.SYSTEM.exists(packDir)} downloaded=${manager.isSupertonicModelDownloaded()}")
        controller.close()
        log("done")
    }

    /** writePcm16Wav's 44-byte header: sample rate at byte 24, 16-bit mono samples after. */
    private fun wavSummary(bytes: ByteArray): String {
        fun le(at: Int, n: Int) = (0 until n).fold(0) { acc, i -> acc or ((bytes[at + i].toInt() and 0xFF) shl (8 * i)) }
        val sampleRate = le(24, 4)
        val samples = (bytes.size - 44) / 2
        val peak = (0 until samples).maxOfOrNull { i -> kotlin.math.abs(le(44 + i * 2, 2).toShort().toInt()) } ?: 0
        return "sampleRate=$sampleRate durationMs=${if (sampleRate > 0) samples * 1_000L / sampleRate else 0} peak=${peak / 32767f}"
    }

    private fun log(message: String) = println("SupertonicPackSelfTest: $message")

    private const val VOICE = "supertonic:0"
    private val SENTENCES = listOf(
        "The parrot read the whole chapter aloud.",
        "Nobody in the library minded at all.",
    )
}
