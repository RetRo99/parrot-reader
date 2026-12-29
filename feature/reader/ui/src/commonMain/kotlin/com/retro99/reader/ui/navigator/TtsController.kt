package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.isEndpointVoice
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.PreparationPause
import com.retro99.reader.ui.tts.SpeakWordFailure
import com.retro99.reader.ui.tts.TtsChapterPreparationRequest
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.reader.ChapterAudioQueueEntry
import com.retro99.reader.ui.reader.DropboxAccessInfo
import com.retro99.reader.ui.reader.DropboxSheetUi
import com.retro99.reader.ui.reader.PreparedChapterCloudInputs
import com.retro99.reader.ui.reader.PreparedChapterQueue
import com.retro99.reader.ui.reader.PreparedChapterMeasured
import com.retro99.reader.ui.reader.PreparedChapterStatus
import com.retro99.reader.ui.reader.PreparedChapterText
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.reader.ui.tts.SpeakWordState
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.TtsVoicePreparationState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

data class ChapterPreparationOffer(val playingHref: String, val nextHref: String, val chapterRevision: Long)

data class QueuedChapterStorageBlock(val jobId: String, val chapterHref: String)

sealed interface TtsPlaybackOperation {
    val correlationId: String
    val action: TtsPlaybackAction
    val isRetry: Boolean

    data class Attempted(
        override val correlationId: String,
        override val action: TtsPlaybackAction,
        override val isRetry: Boolean,
    ) : TtsPlaybackOperation

    data class Succeeded(
        override val correlationId: String,
        override val action: TtsPlaybackAction,
        override val isRetry: Boolean,
        val durationMs: Long,
    ) : TtsPlaybackOperation

    data class Failed(
        override val correlationId: String,
        override val action: TtsPlaybackAction,
        override val isRetry: Boolean,
        val durationMs: Long,
        val reasonCode: TtsPlaybackFailureReason,
        val error: Throwable? = null,
    ) : TtsPlaybackOperation

    data class Cancelled(
        override val correlationId: String,
        override val action: TtsPlaybackAction,
        override val isRetry: Boolean,
        val durationMs: Long,
        val reasonCode: TtsPlaybackFailureReason,
    ) : TtsPlaybackOperation
}

enum class TtsPlaybackAction(val analyticsValue: String) {
    CONTROLS("controls"),
    SENTENCE_TAP("sentence_tap"),
    CHAPTER("chapter"),
    RESUME("resume"),
    PREVIEW_RESUME("preview_resume"),

    /** Narration restarted because the voice, the speed or the pitch changed. */
    SETTINGS_CHANGE("settings_change"),
    ACTIVE_PLAYBACK("active_playback"),
}

/** A start the user asked for (Play, a chapter, a sentence), not a restart for a changed setting or a preview's end. */
fun TtsPlaybackAction.isUserStart(): Boolean = this != TtsPlaybackAction.SETTINGS_CHANGE && this != TtsPlaybackAction.PREVIEW_RESUME

enum class TtsPlaybackFailureReason(val analyticsValue: String) {
    PERMISSION_DENIED("permission_denied"),
    CONTENT_UNAVAILABLE("content_unavailable"),
    CHAPTER_UNAVAILABLE("chapter_unavailable"),
    SYNTHESIS_FAILED("synthesis_failed"),

    /**
     * The selected voice is not on this device (a Kokoro pack never downloaded here) and the
     * sentence has no prepared audio. Playback stops; it never reads on in another voice.
     */
    VOICE_UNUSABLE("voice_unusable"),
    PLAYER_UNAVAILABLE("player_unavailable"),
    PLAYER_ERROR("player_error"),
    START_TIMEOUT("start_timeout"),

    /** The typed-in speech server refused the key (401, 403). */
    ENDPOINT_KEY_REFUSED("endpoint_key_refused"),

    /** The typed-in speech server could not be reached, is not allowed to be (plain http off this network) or has no such address. */
    ENDPOINT_UNREACHABLE("endpoint_unreachable"),

    /** The typed-in speech server took too long. */
    ENDPOINT_TIMEOUT("endpoint_timeout"),

    /** The typed-in speech server is on a private address and the phone is not on Wi-Fi or Ethernet. */
    ENDPOINT_LOCAL_ONLY("endpoint_local_only"),

    /** The typed-in speech server answered with something else than speech, or is not fully set up on this phone. */
    ENDPOINT_FAILED("endpoint_failed"),
    OPERATION_CANCELLED("operation_cancelled"),
    UNEXPECTED_ERROR("unexpected_error"),
}

const val TTS_SYSTEM_VOICE_KEY = "system"

/** Whether [this] is one of the typed-in speech server's reasons, which the Listening sheet shows in place, with an exit. */
val TtsPlaybackFailureReason?.isSpeechServerFailure: Boolean
    get() = this == TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED || this == TtsPlaybackFailureReason.ENDPOINT_UNREACHABLE ||
        this == TtsPlaybackFailureReason.ENDPOINT_TIMEOUT || this == TtsPlaybackFailureReason.ENDPOINT_FAILED ||
        this == TtsPlaybackFailureReason.ENDPOINT_LOCAL_ONLY

/**
 * What the Listening sheet names for a failed start on [voiceId]: a start that did not sound within its limit on the speech server's
 * voice is the server being too slow, not a slow phone.
 */
fun TtsPlaybackFailureReason.forVoice(voiceId: String?): TtsPlaybackFailureReason =
    if (this == TtsPlaybackFailureReason.START_TIMEOUT && voiceId.isEndpointVoice()) TtsPlaybackFailureReason.ENDPOINT_TIMEOUT else this

/** The reason the screen shows for a failure of the typed-in speech server. */
fun com.retro99.reader.domain.tts.endpoint.SpeechFailure.endpointFailureReason(): TtsPlaybackFailureReason = when (this) {
    com.retro99.reader.domain.tts.endpoint.SpeechFailure.UNAUTHORIZED -> TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED
    com.retro99.reader.domain.tts.endpoint.SpeechFailure.TIMEOUT -> TtsPlaybackFailureReason.ENDPOINT_TIMEOUT
    com.retro99.reader.domain.tts.endpoint.SpeechFailure.LOCAL_NETWORK_ONLY -> TtsPlaybackFailureReason.ENDPOINT_LOCAL_ONLY
    com.retro99.reader.domain.tts.endpoint.SpeechFailure.NETWORK,
    com.retro99.reader.domain.tts.endpoint.SpeechFailure.INSECURE,
    com.retro99.reader.domain.tts.endpoint.SpeechFailure.NOT_FOUND -> TtsPlaybackFailureReason.ENDPOINT_UNREACHABLE
    else -> TtsPlaybackFailureReason.ENDPOINT_FAILED
}

/** A sentence spoken to its end, and the chapter it belongs to. */
data class FinishedTtsSentence(
    val chapterHref: String?,
    val sentence: TtsSentence,
) {
    override fun toString(): String =
        "FinishedTtsSentence(index=${sentence.index}, chars=${sentence.text.length})"
}

enum class TtsPreviewState {
    IDLE,
    LOADING,
    SPEAKING,
}

interface TtsController : NarrationController {

    override val isPlaying: Flow<Boolean>

    override val isLoading: Flow<Boolean>

    override val isPlaybackStartPending: Flow<Boolean>

    override val chapterCompleted: Flow<String>

    val currentSentence: Flow<TtsSentence?>

    /** The page follows the voice; false after a page turned by hand (RA-13). */
    val isFollowingVoice: Flow<Boolean>
        get() = flowOf(true)

    /** "Back to the voice": the page follows the voice again, from the sentence being read. */
    fun followVoice() = Unit

    /** The reader moved the page itself (a turn, a Contents, search or bookmark pick): a reopen's landing ends. */
    fun onUserNavigation() = Unit

    fun onReaderPageTurn() = onUserNavigation()

    /** The page's viewport changed height: the page is cut again, which is not a page turned by hand (QA-BUG-2733). */
    fun onViewportResized() = Unit

    /**
     * The reader made a deliberate jump (a Contents entry, a search result, a bookmark, highlight or note, any other go-to), as
     * against a swipe, a tap, a scroll or a volume key. A reading paused until now no longer resumes where the voice stopped:
     * Play starts at the place the jump lands on (QA-BUG-0724). Call it after [onUserNavigation], before the page moves.
     */
    fun onDeliberateJump() = Unit

    /**
     * Set when the last Play took the page back to where the voice paused (or to the place a jump chose) from a page the reader
     * had left it on; null when Play found the page there, and again once the reader moves the page. The seam for the notice
     * "Back where the voice paused" (QA-BUG-0724, run 2).
     */
    val playWentBack: Flow<PlayWentBack?>
        get() = flowOf(null)

    /** Read aloud is still reading this book from before this reader opened (RA-11). */
    fun isReadingThisBook(): Boolean = false

    /** The web voice keeps one controller for the book while its readers come and go. */
    fun readerOpened(info: NowPlayingInfo) = Unit

    /** The visible reader is leaving with this reading position, before disposing its navigator. */
    fun readerClosing(href: String?, progression: Double?) = Unit

    fun readerClosed() = Unit

    /**
     * The reader closes with a sleep timer running: reading that goes on without the screen
     * (RA-11) still ends when it runs out. Call before [close].
     */
    fun keepSleepTimerAfterClose(timer: KeptSleepTimer) = Unit

    /** The sleep timer the reading kept while the reader was closed, taken back once; null when none. */
    fun sleepTimerKeptWhileClosed(): KeptSleepTimer? = null

    /** Saved voice id only while the engine is actually playing its prepared audio. */
    val playingPreparedVoiceId: Flow<String?>
        get() = flowOf(null)

    /** RA-15: sentences of the chapter read live because they changed since it was prepared; null when none. */
    val preparedReadLive: Flow<com.retro99.reader.ui.tts.PreparedReadLive?>
        get() = flowOf(null)

    /** Emits each sentence once its audio has finished, never on start. */
    val finishedSentences: Flow<FinishedTtsSentence>
        get() = emptyFlow()

    /** Number of sentences in the chapter currently loaded for playback; 0 when none. */
    val sentenceCount: Flow<Int>
        get() = flowOf(0)

    /** The sentence's number in its chapter as the Listening sheet shows it. */
    fun sentenceNumber(sentence: TtsSentence): Int = sentence.index + 1

    val previewState: Flow<TtsPreviewState>

    /**
     * State of the dictionary "speak word" path. Deliberately separate from [previewState]:
     * a word tap must not touch the Voices-sheet state or the narration loading indicator.
     */
    val wordState: Flow<SpeakWordState>
        get() = flowOf(SpeakWordState.Idle)

    /** Emits once per failed word synthesis; the UI shows one line for a few seconds. */
    val wordFailures: Flow<SpeakWordFailure>
        get() = emptyFlow()

    /** Whether a speaker button should show for a word in [language]. */
    suspend fun canSpeakWord(language: String): Boolean = false

    /** Speaks the selected surface form; replaces any word request in flight. */
    fun speakWord(word: String, language: String) = Unit

    /** Speaks [text] as typed (a pronunciation fix's respelling keeps its capitals and hyphens), through the same path as [speakWord]. */
    fun speakText(text: String, language: String) = Unit

    /** Whether a whole sentence in [language] can be spoken: any offline voice of that language, not only English. */
    suspend fun canSpeakSentence(language: String): Boolean = canSpeakWord(language)

    /** Speaks a translated or original sentence of language mode in [language]; replaces any word request in flight. */
    fun speakSentence(text: String, language: String) = speakText(text, language)

    /**
     * Bilingual read-along: while set, read-aloud speaks each sentence and then its translation from [from] into [to]
     * with [translator]. With [translationOnly] (Listen translated) it speaks only the translation. Null clears it. A change applies from the next sentence.
     */
    fun setBilingual(translator: com.retro99.base.ui.translate.SentenceTranslator?, from: String?, to: String?, translationOnly: Boolean = false) = Unit

    /** Whether this controller reads translations aloud (Listen translated, and bilingual unless [readsBilingual] says otherwise); false hides those choices. */
    val readsTranslations: Boolean get() = false

    /** Whether it also reads each sentence and then its translation (bilingual); the web reads only Listen translated. */
    val readsBilingual: Boolean get() = readsTranslations

    /** Why a translation was left out of bilingual reading; once per reason. */
    val bilingualHints: Flow<com.retro99.reader.ui.tts.BilingualHint>
        get() = emptyFlow()

    /** Cancels the word request without touching read-aloud's synthesis. */
    fun stopWord() = Unit

    /** Loads a downloaded neural engine ahead of the first tap. Never downloads anything. */
    fun warmUpWordVoice(language: String) = Unit

    val voicePreparationState: Flow<TtsVoicePreparationState>

    /** Emits when the chosen voice could not start, or stalled, and another reads instead (the web's Kokoro); the UI says so once. */
    val voiceFallbacks: Flow<TtsVoiceFallback>
        get() = emptyFlow()

    /** Whether this platform can prepare chapter audio at all; without it no row offers to. */
    val canPrepareChapters: Boolean
        get() = false

    /**
     * Progress of the one chapter preparation, whichever chapter it belongs to. The default
     * is the answer on a platform without preparation: nothing ever runs.
     */
    val chapterPreparation: Flow<TtsChapterPreparationState>
        get() = flowOf(TtsChapterPreparationState.Idle)

    /** Whether iOS has paused the running chapter (design D2); Android and the web never pause. */
    val preparationPause: Flow<PreparationPause>
        get() = flowOf(PreparationPause.NONE)

    /** "iPhone" or "iPad" where the row uses D2's iPhone wording; null keeps Android's. */
    val preparationDeviceName: String?
        get() = null

    /**
     * What this device has actually measured while preparing with the voice selected now,
     * for the estimate on the "Prepare this chapter" button. The default is the answer on a
     * platform that prepares nothing: no measurements, so the fixed figures are used.
     */
    val preparedChapterMeasured: Flow<PreparedChapterMeasured>
        get() = flowOf(PreparedChapterMeasured())

    /**
     * How much text [chapterHref] holds, for the estimate on the row before anything is
     * pressed. Null while it is being read and whenever it cannot be known. Reading it
     * only counts the loaded page: it starts no synthesis and no service, and leaves a
     * read-aloud session and the sentences it has loaded alone.
     */
    fun preparedChapterText(chapterHref: String): Flow<PreparedChapterText?> = flowOf(null)

    /** Prepared audio for [chapterHref] with the voice, speed and pitch selected now. */
    fun preparedChapterAudio(chapterHref: String): Flow<TtsPreparedChapterAudio> =
        flowOf(TtsPreparedChapterAudio.NotPrepared)

    /**
     * What Parrot Cloud holds for [chapterHref] and what backing it up or
     * fetching it is doing. The default is the answer on a platform without
     * prepared audio at all: nothing, which the row then says nothing about.
     */
    fun preparedChapterCloud(chapterHref: String): Flow<PreparedChapterCloudInputs> =
        flowOf(PreparedChapterCloudInputs())

    /** Run 5: what the sheet says about Dropbox for the open book (the offer and the card); empty where there is no Dropbox. */
    fun dropboxSheet(): Flow<DropboxSheetUi> = flowOf(DropboxSheetUi())

    /** The offer's Turn on. Returns the server to sign in for when Dropbox still needs the user (null when sharing is on). */
    suspend fun turnOnDropboxSharing(): DropboxAccessInfo? = null

    /** Not now: hides the offer for this book. */
    fun dismissDropboxOffer() = Unit

    /** The card's Download: every chapter Dropbox holds in the chosen voice, current chapter first. */
    suspend fun downloadDropboxAudio(currentChapterHref: String?, mobileDataAccepted: Boolean = false): Boolean = false

    /**
     * The user pressed Download on the row. Never automatic. True means nothing started: the connection is
     * metered and the person has to answer first (QA-BUG-0309); ask again with [mobileDataAccepted].
     */
    suspend fun downloadPreparedChapter(chapterHref: String, mobileDataAccepted: Boolean = false): Boolean = false

    /**
     * Prepares the chapter the reader has loaded, using its sentences as they are at the
     * moment of the press; preparation then continues without the reader.
     */
    suspend fun prepareChapter(
        chapterHref: String,
        /** For the notification's private version only; the public one never names it. */
        chapterTitle: String? = null,
    ): TtsChapterPreparationRequest = TtsChapterPreparationRequest.UNAVAILABLE

    /** Continue an ordinary partial with its saved settings when it is still the same voice. */
    suspend fun continueChapterPreparation(
        chapterHref: String,
        chapterTitle: String? = null,
    ): TtsChapterPreparationRequest = prepareChapter(chapterHref, chapterTitle)

    /** Records the user's per-chapter choice without changing the saved audio. */
    suspend fun setChapterReadLive(chapterHref: String, readLive: Boolean) = Unit

    /** Resumes an other-voice partial with its saved voice, when that exact pack is installed. */
    suspend fun prepareRestWithSavedVoice(
        chapterHref: String,
        chapterTitle: String? = null,
    ): TtsChapterPreparationRequest = prepareChapter(chapterHref, chapterTitle)

    /**
     * RA-35: stops this book's running and queued chapters made in another voice and queues
     * the same chapters in the voice selected now. What was already made stays on the phone.
     */
    suspend fun prepareInChosenVoice(chapterHref: String): TtsChapterPreparationRequest =
        TtsChapterPreparationRequest.UNAVAILABLE

    /** Stops the preparation after the sentence in flight; what it prepared is kept. */
    fun cancelChapterPreparation() = Unit

    /**
     * Where [chapterHref] stands with the chapter-audio queue: in it and how far down, or
     * only that something else is preparing. Empty on a platform that prepares nothing.
     */
    fun preparedChapterQueue(chapterHref: String): Flow<PreparedChapterQueue> =
        flowOf(PreparedChapterQueue())

    /** The whole queue, for the "Chapter audio" sheet and the Settings row. */
    val chapterAudioQueue: Flow<List<ChapterAudioQueueEntry>>
        get() = flowOf(emptyList())

    /** Takes one chapter out; the active one is stopped first, and what it did is kept. */
    suspend fun removeChapterFromQueue(jobId: String) = Unit

    /** The running chapter's Stop: as [removeChapterFromQueue], and automatic preparation holds. */
    suspend fun stopChapterInQueue(jobId: String) = Unit

    /** Empties the queue and stops the one preparing now. Prepared audio is untouched. */
    suspend fun clearChapterAudioQueue() = Unit

    /**
     * Whether the voice selected now cannot keep up on this phone, so the row asks loudly
     * (design decision 3). False on a platform that prepares nothing: there is no slow
     * preparation where there is no preparation.
     */
    val isPreparedChapterVoiceSlow: Flow<Boolean>
        get() = flowOf(false)

    /** RA-3 (c): live reading is falling behind right now (three waits over 2 s in a minute). */
    val isLiveFallingBehind: Flow<Boolean>
        get() = flowOf(false)

    /** The next chapter that can be offered after sustained live-generation waits. */
    val chapterPreparationOffer: Flow<ChapterPreparationOffer?>
        get() = flowOf(null)

    /** Takes an offer once and rejects a stale tap after playback moves on. */
    fun answerChapterPreparationOffer(offer: ChapterPreparationOffer): Boolean = false

    val preparationOfferChapter: Flow<Long> get() = flowOf(0L)

    val queuedChapterBlockedByStorage: Flow<QueuedChapterStorageBlock?> get() = flowOf(null)

    fun isChapterPreparationOfferCurrent(offer: ChapterPreparationOffer): Boolean = false

    suspend fun prepareOfferedChapter(
        offer: ChapterPreparationOffer,
        title: String?,
        storageBlockedJobId: String?,
    ): TtsChapterPreparationRequest? = null

    /**
     * Whether this phone will show the preparation's notification. Preparing runs in a
     * foreground service, so a refusal stops it before it starts. True by default: a
     * platform with no notification gate has nothing to refuse.
     */
    val areNotificationsAllowed: Flow<Boolean>
        get() = flowOf(true)

    /** Asks for the notification permission through read-aloud's existing flow. */
    suspend fun requestNotificationPermission() = Unit

    /**
     * Which chapters of the open book have prepared audio, read from the prepared store's
     * manifests without loading any chapter text, keyed by the comparison form of the
     * href. Empty on a platform that prepares nothing.
     */
    fun preparedChapterStatuses(hrefs: List<String>): Flow<Map<String, PreparedChapterStatus>> =
        flowOf(emptyMap())

    /**
     * The open book's own reading order, as normalised chapter hrefs with no duplicates:
     * what the Contents card's "Prepare next 3" chooses from. The spine and not the
     * contents, because several contents entries can share one XHTML file and it is the
     * file that gets prepared.
     */
    suspend fun chapterReadingOrder(): List<String> = emptyList()

    /** The sentences of [chapterHref] straight from the book, for "Previously..."; null when they cannot be read. */
    suspend fun chapterSentenceTexts(chapterHref: String): List<String>? = null

    /**
     * Which of [hrefs] the queue would really accept — a document the reader can read,
     * with text in it. The parity gate's refusal applied before the user presses a button
     * rather than after, so "Prepare next 3" does not quietly queue two.
     */
    suspend fun unpreparableChapters(hrefs: List<String>): Set<String> = hrefs.toSet()

    suspend fun deletePreparedChapter(chapterHref: String, everywhere: Boolean = true) = Unit

    /** Total bytes of prepared audio on the device, for the Settings row. */
    suspend fun preparedAudioBytes(): Long = 0L

    suspend fun deleteAllPreparedAudio() = Unit

    val playbackOperations: Flow<TtsPlaybackOperation>

    suspend fun hasReadableContent(): Boolean

    suspend fun availableVoices(): List<TtsVoice>

    fun selectVoice(voiceId: String?)

    fun previewVoice(voiceId: String?, text: String)

    fun stopPreview()

    suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean = false,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean

    /** The connection costs the user data, so a pack download asks first (QA-BUG-0195). */
    fun isMeteredConnection(): Boolean = false

    /** The sheet's Cancel on a pack download: stops it and drops its partial files; a no-op when none runs (QA-BUG-0196). */
    fun cancelVoicePreparation(voicePackage: NeuralVoicePackage) = Unit

    /**
     * iPhone: why the memory guard refused the last load of [voiceId]'s model ([TtsVoiceFallback.LOW_MEMORY] or
     * [TtsVoiceFallback.OTHER_VOICE_IN_USE]), so a failed [prepareVoice] of a downloaded pack is that and not a failed download.
     * Every other platform, and every other failure: null.
     */
    fun voiceLoadRefusal(voiceId: String?): TtsVoiceFallback? = null

    /** iPhone: the neural voice packages that read in the system voice now, and why; empty everywhere else. */
    val neuralFallbacks: kotlinx.coroutines.flow.StateFlow<Map<NeuralVoicePackage, TtsVoiceFallback>>
        get() = NoNeuralFallbacks

    suspend fun deleteNeuralVoicePackage(
        voicePackage: NeuralVoicePackage,
    ): Boolean

    suspend fun enableSentencePlayback(): Boolean

    fun disableSentencePlayback()

    override fun playFromSentence(fragmentId: String, chapterHref: String?) =
        playFromSentence(fragmentId, chapterHref) {}

    /** Calls [onAccepted] with the operation ID when this request is admitted. */
    fun playFromSentence(fragmentId: String, chapterHref: String?, onAccepted: (String) -> Unit)

    override fun playFromChapterStart(chapterHref: String)

    override fun togglePlayback()

    fun stop()

    /** A chapter skip restarts transport within the same listening session. */
    fun stopForChapterSkip() = stop()

    fun setRate(rate: Float)

    /** The chapter the voice is reading, which the page it moves to belongs to; null when not known (round 7). */
    val readAloudChapterHref: String? get() = null

    fun setPitch(pitch: Float)

    fun skipToNextSentence()

    fun skipToPreviousSentence()

    override fun setPlaybackSpeed(speed: Float) {
        setRate(speed)
    }

    override fun skipForward() {
        skipToNextSentence()
    }

    override fun skipBackward() {
        skipToPreviousSentence()
    }
}

/**
 * "End of ch." handed between the reader and the reading kept after it closed (RA-11): it pauses
 * after the chapter's last sentence (RA-39). Timed timers are the app's own, [SleepTimer].
 */
data class KeptSleepTimer(val atChapterEnd: Boolean = false)

/** Why the chosen downloaded voice gave way to the browser voice. */
enum class TtsVoiceFallback {
    /** It could not load, or could not make a sentence. */
    COULD_NOT_START,
    /** It had started, then a sentence was not ready in time (speech-glue's "late"). */
    TOO_SLOW,
    /** iPhone: not enough free memory for the voice's model, so the system voice reads. */
    LOW_MEMORY,
    /** iPhone: the voice's model did not load, so the system voice reads. */
    LOAD_FAILED,
    /** iPhone: the other neural voice was reading, preparing or loading, so this one could not load yet (not a memory problem). */
    OTHER_VOICE_IN_USE,
}

private val NoNeuralFallbacks = kotlinx.coroutines.flow.MutableStateFlow<Map<NeuralVoicePackage, TtsVoiceFallback>>(emptyMap())
