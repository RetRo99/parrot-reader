@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.retro99.reader.ui.navigator

import kotlin.native.Platform

import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.EpubSpineReader
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.domain.usecase.SaveReaderSettingsUseCase
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import com.retro99.reader.ui.tts.IosPreviewPlayback
import com.retro99.reader.ui.tts.IosReadAloudPlatform
import com.retro99.reader.ui.tts.IosTtsPreparedAacEncoder
import com.retro99.reader.ui.tts.IosWordAudioSource
import com.retro99.reader.ui.tts.IosWordPlayer
import com.retro99.reader.ui.tts.KOKORO_VOICES
import com.retro99.reader.ui.tts.PreparedArchiveResult
import com.retro99.reader.ui.tts.PreparedAudioEncoding
import com.retro99.reader.ui.tts.PreparedBackupAccount
import com.retro99.reader.ui.tts.PreparedChapterDownloadQueue
import com.retro99.reader.ui.tts.PreparedChapterId
import com.retro99.reader.ui.tts.PreparedVoiceSettings
import com.retro99.reader.ui.tts.ReadAloudMediaSession
import com.retro99.reader.ui.tts.TtsAudioGenerator
import com.retro99.reader.ui.tts.TtsEnginePlayerProvider
import com.retro99.reader.ui.tts.TtsModelManager
import com.retro99.reader.ui.tts.TtsPreparedAudioStore
import com.retro99.reader.ui.tts.TtsPreparedChapterArchive
import com.retro99.reader.ui.tts.TtsPreparedStore
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsSentenceAudioSource
import com.retro99.reader.ui.tts.TtsSynthesisResult
import com.retro99.reader.ui.tts.TtsSynthesisStatus
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.writePcm16Wav
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import org.koin.mp.KoinPlatform
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSBundle
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.NSObject
import kotlin.coroutines.resume

/**
 * Debug-only check behind `-ParrotPreparedPlaybackSelfTest YES` (iOSApp.swift), R7b.
 *
 * 1. Key parity (plan R2): for every spine chapter of the bundled sample EPUB and of any
 *    EPUB copied into `Documents/parity/`, the sentence texts the reader's own script gives
 *    in a real WKWebView against the ones `headlessChapterSentenceTexts` gives. Prepared keys
 *    hash those texts, so equal texts mean Android-prepared audio lines up with this page.
 * 2. Prepared playback: `Documents/prepared-fixture.zip` (made here on first run, as Android
 *    makes one: AAC per sentence, packed by the shared archive) is installed through the
 *    download queue's own install, then read aloud with Kokoro selected and no Kokoro pack.
 *    Logs which sentences came from prepared audio, the timeline and the highlights, and the
 *    VOICE_UNUSABLE stop at the next chapter, which has no prepared audio.
 */
object IosPreparedPlaybackSelfTest {

    fun runIfRequested() {
        // QA-BUG-0280: a Release build never runs it, and its launch argument names leave the binary.
        if (!Platform.isDebugBinary) return
        if (!NSUserDefaults.standardUserDefaults.boolForKey("ParrotPreparedPlaybackSelfTest")) return
        MainScope().launch {
            while (KoinPlatform.getKoinOrNull() == null) delay(200)
            runCatching { run() }.onFailure { error -> log("FAILED: $error") }
            log("done")
        }
    }

    private suspend fun run() {
        val bundled = NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub")
            ?: NSBundle.mainBundle.pathForResource("PrideAndPrejudice", "epub", "sample-books")
            ?: return log("FAILED: no bundled sample EPUB")
        val spine = KoinPlatform.getKoin().get<EpubSpineReader>()
        val parityDir = documents() / "parity"
        val extra = FileSystem.SYSTEM.listOrNull(parityDir).orEmpty().filter { path -> path.name.endsWith(".epub") }.sortedBy { it.name }
        for (book in listOf(bundled.toPath()) + extra) parity(book, spine)
        preparedPlayback(bundled, spine)
    }

    // ---------------------------------------------------------------- parity

    private suspend fun parity(book: Path, spine: EpubSpineReader) {
        val text = EpubFileChapterText(book.toString(), spine)
        val hrefs = text.load()
        var matched = 0
        var differ = 0
        var failed = 0
        var sentences = 0
        for (href in hrefs) {
            val xhtml = text.chapterSource(href) ?: run { failed++; log("parity ${book.name} $href: unreadable"); null } ?: continue
            val headless = runCatching { ChapterTextParity.headlessSentences(xhtml) }.getOrNull()
            val reader = readerSentences(xhtml)
            when {
                headless == null || reader == null -> {
                    failed++
                    log("parity ${book.name} $href: FAILED headless=${headless?.size} reader=${reader?.size}")
                }
                headless == reader -> {
                    matched++
                    sentences += headless.size
                    log("parity ${book.name} $href: match ${headless.size} sentences")
                }
                else -> {
                    differ++
                    val at = headless.indices.firstOrNull { i -> headless[i] != reader.getOrNull(i) } ?: headless.size
                    log(
                        "parity ${book.name} $href: DIFFER headless=${headless.size} reader=${reader.size} at $at " +
                            "headless=\"${headless.getOrNull(at)?.take(80)}\" reader=\"${reader.getOrNull(at)?.take(80)}\"",
                    )
                }
            }
        }
        log("parity ${book.name}: $matched match ($sentences sentences), $differ differ, $failed failed, of ${hrefs.size} chapters")
    }

    /** The reader's own script in a bare WKWebView over the chapter, as XHTML (Readium's media type). */
    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    private suspend fun readerSentences(xhtml: String): List<String>? = withTimeoutOrNull(CHAPTER_TIMEOUT_MS) {
        // One per chapter: a chapter the script does not finish on would wedge a shared one.
        val webView = WKWebView(frame = CGRectMake(0.0, 0.0, 390.0, 844.0), configuration = WKWebViewConfiguration())
        val loaded = CompletableDeferred<Unit>()
        val delegate = object : NSObject(), WKNavigationDelegateProtocol {
            override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
                loaded.complete(Unit)
            }
        }
        webView.navigationDelegate = delegate
        try {
            val data = NSString.create(string = xhtml).dataUsingEncoding(NSUTF8StringEncoding) ?: return@withTimeoutOrNull null
            webView.loadData(data, "application/xhtml+xml", "utf-8", NSURL.URLWithString("https://parity.invalid/OEBPS/")!!)
            loaded.await()
            val result = suspendCancellableCoroutine<String?> { continuation ->
                webView.evaluateJavaScript(ChapterTextParity.readerScript()) { value, _ ->
                    if (continuation.isActive) continuation.resume(value as? String)
                }
            } ?: return@withTimeoutOrNull null
            if (!result.contains("\"status\":\"success\"")) return@withTimeoutOrNull null
            ChapterTextParity.readerSentences(result)
        } finally {
            webView.stopLoading()
            webView.navigationDelegate = null
        }
    }

    // ---------------------------------------------------------------- prepared playback

    private suspend fun preparedPlayback(bundled: String, spine: EpubSpineReader) {
        val koin = KoinPlatform.getKoin()
        val text = EpubFileChapterText(bundled, spine)
        val readable = text.load().filter { href -> text.sentenceTexts(href).size >= SENTENCES_PER_CHAPTER }
        if (readable.size < 2) return log("FAILED: fewer than two readable chapters")
        val (chapterA, chapterB) = readable
        val textsA = text.sentenceTexts(chapterA).take(SENTENCES_PER_CHAPTER)
        val kokoro = KOKORO_VOICES.first().id
        val synthesizer = koin.get<TtsSynthesizer>()
        log("kokoro $kokoro needsDownload=${synthesizer.availableVoices().firstOrNull { it.id == kokoro }?.needsDownload}")

        val generator = koin.get<TtsAudioGenerator>()
        val id = PreparedChapterId(BOOK_ID, SERVER_ID, chapterA)
        // As Android's Kokoro would have made it: same voice id, a model version this phone has not.
        val android = PreparedVoiceSettings(kokoro, "android-fixture", 1f, 1f)
        val keys = textsA.map { sentence -> checkNotNull(generator.preparedKeyForPlayback(sentence, kokoro, android.modelVersion, 1f, 1f, language = null)) }
        val archive = TtsPreparedChapterArchive()
        val fixture = documents() / "prepared-fixture.zip"
        if (!FileSystem.SYSTEM.exists(fixture)) makeFixture(fixture, id, android, textsA, keys, archive) ?: return
        log("fixture ${FileSystem.SYSTEM.metadata(fixture).size} bytes at ${fixture.name}")

        // Installed as a downloaded archive is: through the download queue's own install.
        val store = koin.get<TtsPreparedAudioStore>()
        store.store.delete(id)
        val inbox = (TEMP / "self-test-inbox").also { FileSystem.SYSTEM.createDirectories(it) }
        val downloaded = inbox / "fixture.zip"
        FileSystem.SYSTEM.delete(downloaded, mustExist = false)
        FileSystem.SYSTEM.copy(fixture, downloaded)
        val queue = PreparedChapterDownloadQueue(
            store = store.store, archive = archive, inbox = inbox, transfers = koin.get(),
            account = koin.get<PreparedBackupAccount>(), freeBytes = { Long.MAX_VALUE }, scope = MainScope(),
        )
        log("install ${queue.install(id, archive.relativePath(chapterA, android), downloaded)}")
        val manifest = store.store.playableChapter(id) ?: return log("FAILED: nothing playable after install")
        val manifestDurations = manifest.sentences.map { entry -> entry.durationMs }
        log("manifest voice=${manifest.voiceId} model=${manifest.modelVersion} durations=$manifestDurations")
        log("store root excluded from backup=${TtsPreparedAudioStore.isExcludedFromBackup(store.root)}")

        // Kokoro selected, as the synced setting would have it.
        val settings = koin.get<GetReaderSettingsUseCase>()().first()
        koin.get<SaveReaderSettingsUseCase>()(settings.copy(ttsVoiceId = kokoro, ttsRate = 1f, ttsPitch = 1f))

        val source = LoggingSource(generator)
        val engine = TtsReadAloudEngine(
            synthesizer = synthesizer,
            audioGenerator = source,
            mediaSession = koin.get<ReadAloudMediaSession>(),
            playerProvider = koin.get<TtsEnginePlayerProvider>(),
        )
        val stateHolder = koin.get<TtsVoicePreparationStateHolder>()
        val book = SelfTestBook(text, listOf(chapterA, chapterB))
        val controller = ReadAloudController(
            analytics = koin.get(),
            book = ReadAloudBook(BOOK_ID, SERVER_ID, BookType.EBOOK, title = { "Pride and Prejudice" }, cover = { null }),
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
        scope.launch {
            engine.currentSentence.filterNotNull().collect { s ->
                delay(300)
                log("sentence ${s.elementId} durationMs=${engine.currentSentenceDurationMs.value}")
            }
        }
        scope.launch { controller.chapterCompleted.collect { href -> log("chapter completed $href") } }
        val failed = CompletableDeferred<String>()
        scope.launch {
            controller.playbackOperations.collect { operation ->
                log("operation $operation".take(300))
                if (operation is TtsPlaybackOperation.Failed) failed.complete(operation.reasonCode.name)
            }
        }

        log("start in $chapterA; then $chapterB, which has no prepared audio")
        log("enableSentencePlayback=${controller.enableSentencePlayback()}")
        controller.togglePlayback()
        val reason = withTimeoutOrNull(120_000) { failed.await() }
        log(if (reason == null) "FAILED: no stop" else "stopped: $reason")
        log("prepared sentences ${source.prepared.sorted()}; live synthesis attempts ${source.live}")
        log("highlight durations ${book.highlightDurations}; manifest $manifestDurations")
        log("after stop: sessionRunning=${engine.isSessionRunning.value} isPlaying=${engine.isPlaying.value}")
        controller.close()
        engine.close()
        scope.coroutineContext[Job]?.cancel()
        koin.get<SaveReaderSettingsUseCase>()(settings)
    }

    /** What an Android preparation leaves behind, made here: PCM16 WAV, AAC `.m4a`, packed. */
    private suspend fun makeFixture(
        fixture: Path,
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        texts: List<String>,
        keys: List<String>,
        archive: TtsPreparedChapterArchive,
    ): Unit? {
        val work = TEMP / "self-test-fixture"
        FileSystem.SYSTEM.deleteRecursively(work, mustExist = false)
        FileSystem.SYSTEM.createDirectories(work)
        val store = TtsPreparedStore(work / "store", usableBytes = { Long.MAX_VALUE })
        store.begin(id, settings, keys)
        val encoder = IosTtsPreparedAacEncoder()
        texts.forEachIndexed { index, sentence ->
            val wav = work / "$index.wav"
            // A tone as long as the sentence would take to say: the system voice writes float WAVs, not the PCM16 Kokoro gives.
            val ms = (sentence.length * 60).coerceIn(600, 6_000)
            writePcm16Wav(wav, FloatArray(FIXTURE_RATE * ms / 1000) { i -> 0.2f * sin(2 * PI * 440 * i / FIXTURE_RATE).toFloat() }, FIXTURE_RATE)
            val encoding = encoder.encode(wav, work / "$index.m4a")
            val encoded = encoding as? PreparedAudioEncoding.Success ?: return log("FAILED: encoder $index $encoding").let { null }
            store.add(id, keys[index], encoded.file, encoded.durationMs)
        }
        store.markComplete(id)
        val packed = archive.pack(store.chapterDirectory(id), fixture)
        log("fixture made: $packed")
        return if (packed is PreparedArchiveResult.Packed) Unit else null
    }

    internal class LoggingSource(private val delegate: TtsAudioGenerator) : TtsSentenceAudioSource by delegate {
        val prepared = mutableSetOf<String>()
        var live = 0
        var fromPreparedStore = 0

        override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): TtsSynthesisResult {
            live++
            return delegate.synthesize(text, voiceId, rate, pitch, language).also { log("live synthesis $voiceId -> ${it.status}") }
        }

        override suspend fun synthesizeForPlayback(
            text: String,
            voiceId: String?,
            rate: Float,
            synthesisPitch: Float,
            preparedPitch: Float,
            language: String?,
            offlineOnly: Boolean,
        ): TtsSynthesisResult {
            live++
            return delegate.synthesizeForPlayback(text, voiceId, rate, synthesisPitch, preparedPitch, language, offlineOnly)
                .also {
                    // Same-settings prepared audio comes back through here, straight from the store.
                    if (it.file?.toString()?.contains("/tts-prepared/") == true) fromPreparedStore++
                    log("live synthesis $voiceId -> ${it.status} ${it.file?.parent?.name}")
                }
        }

        override suspend fun preparedAudioForPlayback(bookId: String, serverId: String?, chapterHref: String, key: String) =
            delegate.preparedAudioForPlayback(bookId, serverId, chapterHref, key).also { result ->
                if (result?.status == TtsSynthesisStatus.SUCCESS) prepared += "$chapterHref#${key.take(8)}"
                log("prepared lookup ${key.take(8)} -> ${result?.status} ${result?.file?.name}")
            }
    }

    private fun documents(): Path =
        (NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String).toPath()

    private fun log(message: String) = println("PreparedPlaybackSelfTest: $message")

    private val TEMP: Path get() = NSTemporaryDirectory().toPath()
    private const val BOOK_ID = "self-test-prepared"
    private const val SERVER_ID = "self-test-server"
    private const val SENTENCES_PER_CHAPTER = 3
    private const val CHAPTER_TIMEOUT_MS = 20_000L
    private const val FIXTURE_RATE = 24_000

    internal class SelfTestBook(
        private val text: EpubFileChapterText,
        private val chapters: List<String>,
    ) : BookController {
        val highlightDurations = mutableListOf<Long>()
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

        override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) {
            highlightDurations += sentenceDurationMs
            log("highlight ${locator.fragments} durationMs=$sentenceDurationMs")
        }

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
