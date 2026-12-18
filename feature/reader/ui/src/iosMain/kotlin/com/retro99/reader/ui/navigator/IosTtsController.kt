package com.retro99.reader.ui.navigator

import com.github.michaelbull.result.get
import com.retro99.epub.api.EpubSpineReader
import com.retro99.reader.ui.tts.ChapterRangeWords
import com.retro99.reader.ui.tts.NeuralMemoryGuard
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.reader.ui.tts.neuralVoicePackage
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsPreparationProgress
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filter
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.PreparationPauseState
import com.retro99.reader.ui.tts.TtsChapterAudioQueue
import com.retro99.reader.ui.tts.TtsChapterPreparationJob
import com.retro99.reader.ui.tts.TtsPreparedAudioStore
import com.retro99.reader.ui.tts.TtsSynthesisUnderrunRecord
import com.retro99.reader.ui.tts.preparationDeviceName
import com.retro99.analytics.api.Analytics
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.playback.coverPngBytes
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.tts.IosPreviewPlayback
import com.retro99.reader.ui.tts.IosTtsPreparedChapterBackup
import com.retro99.reader.ui.tts.PreparedChapterId
import com.retro99.reader.ui.tts.PreparedVoiceSettings
import com.retro99.reader.ui.tts.IosReadAloudPlatform
import com.retro99.reader.ui.tts.IosWordAudioSource
import com.retro99.reader.ui.tts.IosWordPlayer
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsAudioGenerator
import com.retro99.reader.ui.tts.TtsModelManager
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

/**
 * Read aloud on iPhone: the shared [PreparingReadAloudController], on R3's player, R4's system
 * voice and R8's Kokoro (through [TtsSynthesizer], the iPhone router). Chapters are prepared
 * and backed up as on Android (R16); chapter text comes straight from the EPUB file.
 */
@Scope(ReaderScope::class)
@Scoped(binds = [TtsController::class])
class IosTtsController(
    @Provided analytics: Analytics,
    @Provided publication: EpubPublication,
    @Provided getBookByUuidUseCase: GetBookByUuidUseCase,
    bookController: BookController,
    engine: TtsReadAloudEngine,
    synthesizer: TtsSynthesizer,
    audioGenerator: TtsAudioGenerator,
    modelManager: TtsModelManager,
    preparationStateHolder: TtsVoicePreparationStateHolder,
    supertonicTermsStore: SupertonicTermsStore,
    @Provided getReaderSettingsUseCase: GetReaderSettingsUseCase,
    private val preparedBackup: IosTtsPreparedChapterBackup,
    synthesisUnderruns: TtsSynthesisUnderrunRecord,
    chapterPreparationJob: TtsChapterPreparationJob,
    audioQueue: TtsChapterAudioQueue,
    preparedAudioStore: TtsPreparedAudioStore,
    pauseState: PreparationPauseState,
    @Provided spineReader: EpubSpineReader,
    placeStore: ReadAloudPlaceStore,
    private val memoryGuard: NeuralMemoryGuard,
) : PreparingReadAloudController(
    analytics = analytics,
    // The place is kept as on Android (RA-12): the same preference use cases.
    book = placeStore.book(
        serverId = publication.serverId,
        bookUuid = publication.bookUuid,
        bookType = publication.bookType,
        language = publication.language,
        title = {
            getBookByUuidUseCase(publication.serverId, publication.bookUuid).firstOrNull()?.get()?.title
        },
        // RA-20: the cover the app already shows, from the image loader's cache; never fetched for the lock screen.
        cover = {
            getBookByUuidUseCase(publication.serverId, publication.bookUuid).firstOrNull()?.get()?.coverUrl
                ?.let { url -> coverPngBytes(url, cacheKey = publication.bookUuid, network = false) }
        },
    ),
    epubPublication = publication,
    bookController = bookController,
    engine = engine,
    synthesizer = synthesizer,
    voicePacks = modelManager,
    platform = IosReadAloudPlatform(synthesizer, preparationStateHolder, modelManager::availableBytes),
    preparationStateHolder = preparationStateHolder,
    previewPlayer = IosPreviewPlayback(synthesizer),
    wordAudioSource = IosWordAudioSource(audioGenerator, engine),
    wordPlayer = IosWordPlayer(),
    otherWordInterruptions = emptyList(),
    supertonicTermsStore = supertonicTermsStore,
    getReaderSettingsUseCase = getReaderSettingsUseCase,
    synthesisUnderruns = synthesisUnderruns,
    chapterPreparationJob = chapterPreparationJob,
    audioQueue = audioQueue,
    preparedStore = { preparedAudioStore.store },
    preparedChapterBackup = preparedBackup,
    chapterText = EpubFileChapterText(publication.filePath.orEmpty(), spineReader),
    // The app's own range words (as Android's), read in init; values/strings.xml's English until then.
    chapterRange = { first, last -> LoadedChapterRangeWords.words?.range(first, last) ?: "$first – $last" },
    chapterRangeMore = { first, count -> LoadedChapterRangeWords.words?.more(first, count) ?: "$first and $count more" },
    pauseState = pauseState,
    // No notification on iPhone (design D2): nothing to ask for.
    ensurePreparationAllowed = { true },
) {
    private val bookUuid = publication.bookUuid
    private val bookLanguage = publication.language
    private val serverId = publication.serverId
    private val voices = synthesizer

    override val preparationDeviceName: String? = preparationDeviceName()

    // A neural voice that could not load, or had no memory to, reads in the system voice for the session; the reader says so.
    // From the guard's per-package state: another package's later fallback never hides this reader's.
    override val voiceFallbacks: Flow<TtsVoiceFallback> = memoryGuard.fallbacksFor(::chosenVoiceId).map { it.reason }

    /** The voice the user chose, whatever the guard made of it. */
    private fun chosenVoiceId(): String? = super.voiceId

    // A fallback, or the other voice busy (not sticky): the system voice reads meanwhile.
    override val voiceId: String? get() = super.voiceId.takeUnless { memoryGuard.readsSystemVoice(it) }

    /** A voice picked on purpose gets another try; only its own package's fallback goes, another package's stays. */
    override fun selectVoice(voiceId: String?) {
        voiceId.neuralVoicePackage()?.let(memoryGuard::clearFallback)
        memoryGuard.readerChose(voiceId)
        super.selectVoice(voiceId)
    }

    override val neuralFallbacks: StateFlow<Map<NeuralVoicePackage, TtsVoiceFallback>> get() = memoryGuard.fallenBack

    // A prepare that fails after the guard refused the load is that and not a failed download; an earlier refusal must not count.
    override suspend fun prepareVoice(voiceId: String?, updateToLatest: Boolean, onProgress: (TtsPreparationProgress) -> Unit): Boolean {
        voiceId.neuralVoicePackage()?.let(memoryGuard::clearLoadOutcome)
        return super.prepareVoice(voiceId, updateToLatest, onProgress)
    }

    override fun voiceLoadRefusal(voiceId: String?): TtsVoiceFallback? = memoryGuard.loadRefusal(voiceId.neuralVoicePackage())

    // The neural model counts as in use from the warm-up before the first sentence until the engine has taken over.
    override suspend fun <T> asReader(block: suspend () -> T): T {
        memoryGuard.readerChose(super.voiceId)
        return memoryGuard.forReader(block)
    }

    // On iPhone a start whose warm-up the guard refused reads on in the voice in force (the system voice), not SYNTHESIS_FAILED.
    override val readsOnAfterRefusedWarmUp: Boolean get() = true

    override suspend fun <T> asReaderStart(action: TtsPlaybackAction, block: suspend () -> T): T =
        memoryGuard.readerStart(super.voiceId, isUserStart = action.isUserStart(), block = block)

    override fun chapterStartBegins() = memoryGuard.chapterStarting()

    override fun chapterStartFinished() = memoryGuard.chapterStarted()

    init {
        // A book opened: the fallback notice is told once per book (QA-BUG-0292).
        memoryGuard.bookChanged("$serverId/$bookUuid")
        // A neural voice that gives way mid-reading (after a release, on resume) is replaced at once, not at the next Play start.
        // Only the reader whose chosen voice is the one that fell back (the stream is app-wide).
        // That restart is a settings restart, which keeps the system voice; the next Play or chapter asks memory again (NeuralMemoryGuard.readerStart).
        controllerScope.launch {
            memoryGuard.restartsFor(::chosenVoiceId).collect { voiceChangedUnderneath() }
        }
        // The other voice's chapter preparation ended: a voice that waited for it reads in its own voice again, from the sentence it is on.
        controllerScope.launch {
            memoryGuard.otherVoiceFreeMoments(chapterPreparationJob.state.map { it is TtsChapterPreparationState.Running })
                .collect { if (memoryGuard.otherVoiceFreed(chosenVoiceId())) voiceChangedUnderneath() }
        }
        // A session that pauses or ends while the app is in the background (lock screen, headset, a call, the sleep timer) lets its model go.
        controllerScope.launch { engine.isSessionRunning.filter { running -> !running }.collect { memoryGuard.onSessionIdle() } }
        // Read again on every open, so a language changed in the app since is followed.
        controllerScope.launch { runCatching { ChapterRangeWords.load() }.onSuccess { LoadedChapterRangeWords.words = it } }
    }

    /** The spine is read from the file once; the shared member reads it without suspending. */
    override suspend fun chapterReadingOrder(): List<String> = runCatching { (chapterText as EpubFileChapterText).load() }.getOrDefault(emptyList())

    /**
     * Plan 3.6: a voice that is not on this phone can still read what another device prepared
     * and backed up, so that copy is fetched first. A voice that is here reads live and needs no fetch.
     */
    override suspend fun beforeChapterPlays(chapterHref: String?) {
        // The voice in force for this start (memory is asked again after a fallback by a start the user asked for: asReaderStart).
        memoryGuard.readerChose(super.voiceId)
        warmUpNeuralVoice(chapterHref)
        val href = chapterHref ?: return
        if (voices.availableVoices().firstOrNull { it.id == voiceId }?.needsDownload != true) return
        val settings = PreparedVoiceSettings(voiceId, voices.activeModelVersion(voiceId), rate, pitch).forBook(bookLanguage)
        // As Android's cloudVoiceCandidates, but the selected voice stays in even when it needs
        // download: that is the case this path exists for.
        val candidates = voices.availableVoices().mapNotNull { voice ->
            val modelVersion = runCatching { voices.activeModelVersion(voice.id) }.getOrNull()
            if (voice.isNeural && modelVersion == null) return@mapNotNull null
            PreparedVoiceSettings(voice.id, modelVersion, rate, pitch).forBook(bookLanguage) to voice.name.substringBefore('(').trim()
        }
        preparedBackup.fetchBeforePlaying(PreparedChapterId(bookUuid, serverId, href), settings, candidates)
    }

    /**
     * Loads the chosen neural voice's model before the first sentence, so the memory guard can
     * refuse it, or the load fail, while the system voice can still take over at no gap
     * ([voiceId] reads the fallback). A chapter that plays from prepared audio loads nothing.
     */
    private suspend fun warmUpNeuralVoice(chapterHref: String?) {
        val chosen = super.voiceId
        if (chosen.neuralVoicePackage() == null || memoryGuard.hasFallenBack(chosen)) return
        val prepared = chapterHref?.let { preparedChapterAudio(it).firstOrNull() }
        if (prepared is TtsPreparedChapterAudio.Ready && !prepared.anotherVoice && !prepared.readLive) return
        // The reader asking for the switch may let go of its own previous engine (Kokoro to Supertonic mid-reading).
        memoryGuard.forReader { voices.warmUp(chosen) }
    }
}

/** The shared controller's range lambdas cannot suspend, so the words are read ahead into here. */
private object LoadedChapterRangeWords {
    var words: ChapterRangeWords? = null
}
