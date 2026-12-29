package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.base.file.systemFileSystem
import co.touchlab.kermit.Logger
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.tts.ListeningActivityRecorder
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryDatabase
import com.retro99.database.api.tts.TtsDeviceVoiceSentenceCompletion
import com.retro99.reader.domain.pronunciation.ScopedPronunciationRule
import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import com.retro99.reader.ui.playback.ListeningSession
import com.retro99.reader.ui.playback.ListeningSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlin.time.TimeSource
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Single
import okio.ByteString.Companion.encodeUtf8
import okio.FileNotFoundException
import okio.FileSystem
import okio.Path
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

data class TtsPlaybackInfo(
    val serverId: String,
    val bookUuid: String,
    val bookType: BookType,
    val bookTitle: String,
    val chapterTitle: String?,
    val coverArtwork: ByteArray?,
    val chapterHref: String? = null,
    /** Each sentence's chapter line, by sentence index (RA-38). */
    val sentenceChapterTitles: List<String?> = emptyList(),
    /** The book's last chapter: its end is the book's end, where Next stays put (RA-29). */
    val isLastChapter: Boolean = false,
    /** The book's BCP 47 language (EpubPublication.language), null when unknown; Supertonic speaks it (RA-62). */
    val bookLanguage: String? = null,
    val offlineVoicesOnly: Boolean = false,
) {
    /** The chapter while sentence [index] plays; null when it has none or is named like the book. */
    fun chapterTitleAt(index: Int): String? =
        (if (sentenceChapterTitles.isEmpty()) chapterTitle else sentenceChapterTitles.getOrNull(index))
            ?.trim()?.takeUnless { it.isEmpty() || it.equals(bookTitle.trim(), ignoreCase = true) }

    /** The media title and artist while sentence [index] plays: chapter and book, or book and Parrot (RA-38). */
    fun mediaLinesAt(index: Int): Pair<String, String> =
        chapterTitleAt(index)?.let { chapter -> chapter to bookTitle } ?: (bookTitle to "Parrot")
}

class TtsPlaybackStartException(
    val reasonCode: TtsPlaybackFailureReason,
    cause: Throwable? = null,
) : IllegalStateException("TTS playback start failed (${reasonCode.analyticsValue})", cause)

@Single
class TtsReadAloudEngine(
    private val synthesizer: TtsSynthesizer,
    private val audioGenerator: TtsSentenceAudioSource,
    private val mediaSession: ReadAloudMediaSession,
    private val playerProvider: TtsEnginePlayerProvider,
    /** The engine's own context; a host test supplies a test dispatcher here. */
    mainContext: CoroutineContext = Dispatchers.Main.immediate,
    /**
     * Where a wait for synthesis mid-session is reported — the TTS-F26 gap. A report only:
     * see [getOrSynthesize]. No default: the Koin compiler plugin skips defaulted
     * parameters, which gave the app engine a record of its own that the Listen sheet
     * never read. Host tests get their own through the constructor below.
     */
    private val underruns: TtsSynthesisUnderrunRecord,
    private val deviceVoiceHistory: TtsDeviceVoiceChapterHistoryDatabase? = null,
    private val listeningActivity: ListeningActivityRecorder? = null,
) : AutoCloseable {

    constructor(
        synthesizer: TtsSynthesizer,
        audioGenerator: TtsSentenceAudioSource,
        mediaSession: ReadAloudMediaSession,
        playerProvider: TtsEnginePlayerProvider,
        mainContext: CoroutineContext = Dispatchers.Main.immediate,
        deviceVoiceHistory: TtsDeviceVoiceChapterHistoryDatabase? = null,
        listeningActivity: ListeningActivityRecorder? = null,
    ) : this(
        synthesizer, audioGenerator, mediaSession, playerProvider, mainContext,
        TtsSynthesisUnderrunRecord(), deviceVoiceHistory, listeningActivity,
    )

    private sealed interface PreparedChapterSource {
        data object Unresolved : PreparedChapterSource
        data object Exact : PreparedChapterSource
        data object Live : PreparedChapterSource
        data class PreparedOther(
            val chapter: TtsPreparedChapterPlayback,
            val speed: Float,
            val pitch: Float,
            val anotherVoice: Boolean,
        ) : PreparedChapterSource
    }

    data class PlaybackFailure(
        val correlationId: String?,
        val reasonCode: TtsPlaybackFailureReason,
        val error: Throwable,
    )

    private val scope = CoroutineScope(SupervisorJob() + mainContext)

    // Keep chapter-wide work off the main thread and on a host test's scheduler.
    private val keyContext: CoroutineContext =
        if (mainContext[ContinuationInterceptor] is MainCoroutineDispatcher) Dispatchers.Default else kotlin.coroutines.EmptyCoroutineContext

    private data class LiveSaveKeyIdentity(
        val fingerprint: String,
        val settings: PreparedVoiceSettings,
        val language: String?,
        val rules: List<ScopedPronunciationRule>,
    )

    private var liveKeys: Pair<LiveSaveKeyIdentity, Lazy<List<String>?>>? = null
    private var player: TtsEnginePlayer? = null
    private var volume = 1f
    private var ownsPlayer = false

    private var sentences: List<TtsSentence> = emptyList()
    private var currentIndex: Int = -1
    private var voiceId: String? = null

    /** The voice live reading last started with; null before the first chapter. */
    internal val liveVoiceId: String? get() = voiceId

    /**
     * Cast: which voice reads each piece of each sentence of the chapter, asked once per chapter and voice. Null reads every
     * sentence in the one voice. Set by the cast controller; a sentence it names is read live (prepared audio has one voice).
     */
    internal var castSource: (suspend (info: TtsPlaybackInfo, sentenceTexts: List<String>, narratorVoice: String?) -> List<List<com.retro99.reader.domain.cast.SpokenPiece>?>?)? = null
    private var castPieces: List<List<com.retro99.reader.domain.cast.SpokenPiece>?>? = null
    private var castPiecesFor: Pair<String?, String?>? = null

    /** The cast changed (switch, correction, voice): the pieces are asked again and the sentences not yet played are made again. */
    internal suspend fun castChanged() {
        // The player belongs to the engine's own thread: the controller calls from a background one (QA-BUG-0451).
        val dispatcher = scope.coroutineContext[ContinuationInterceptor] ?: return castChangedHere()
        kotlinx.coroutines.withContext(dispatcher) { castChangedHere() }
    }

    private suspend fun castChangedHere() {
        castPieces = null
        castPiecesFor = null
        if (currentIndex < 0 || sentences.isEmpty()) return
        val at = currentIndex
        generation++
        dropParts(all = true); readyFiles.clear(); ownEndpointFailures.clear(); releaseJoinedPins(); readyDurationsMs.clear(); readyPrimingUs.clear(); readyLiveAudio.clear()
        cancelPrefetch(); cancelActiveSynthesis()
        player?.stop()
        playFrom(at, voiceId, rate, pitch, completeChapterOnEnd)
    }

    private suspend fun loadCastPieces(voice: String?) {
        val info = playbackInfo
        val key = info?.chapterHref to voice
        if (castPiecesFor == key) return
        // The key is set only once the plan is built: a cancelled build must not make the next call return early.
        val plan = if (info == null) null else try {
            val texts = sentences.map { it.text }
            // Reading the chapter text and building its plan is heavy: not on the main thread.
            withContext(keyContext) { castSource?.invoke(info, texts, voice) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        castPieces = plan
        castPiecesFor = key
        if (castSource != null) runCatching { Logger.i(tag = TAG) { "Cast plan ${info?.chapterHref}: " + (plan?.let { p -> "${p.count { it != null }} of ${p.size} sentences with a voice" } ?: "none (narrator reads)") } }
    }
    private var rate: Float = 1f
    private var pitch: Float = 1f
    private var completeChapterOnEnd: Boolean = true

    /** The chapter read to its end and nothing else started since: Previous reads it again (RA-7). */
    private var endedChapter = false

    // The book's end outlives a stop (RA-29), the gap between chapters does not.
    private var chapterGapOpen = false

    /** The book's last chapter read to its end and nothing started since: Next stays put (RA-29). */
    internal var bookEnded = false
        private set

    // The chapter found to be the book's last with text (book, chapter): its end ends the book again (round 7, 6a).
    private var bookEndedIn: Pair<String?, String?>? = null

    private enum class HandOver { NONE, RUNNING, PAUSED }

    // A chapter read to its end until the next one's first sentence: the session holds on through it (RA-47).
    private val handOver = MutableStateFlow(HandOver.NONE)

    /** Between a chapter's end and the next chapter's first sentence (RA-47). */
    val isHandingOver: Boolean
        get() = handOver.value != HandOver.NONE

    /** [isHandingOver] as it changes. */
    val handingOver: Flow<Boolean> = handOver.map { it != HandOver.NONE }

    /** The hand-over paused by the user: it waits for Play, it does not end (F13c A). */
    val isHandOverPaused: Boolean
        get() = handOver.value == HandOver.PAUSED

    /**
     * A session holds the voice: playing, starting, handing over to the next chapter, or paused. Pause is not idle (the memory
     * guard must not drop the model between Pause and Play); [isSessionRunning] is false while paused.
     */
    val isInUse: Boolean
        get() = isSessionRunning.value || isPauseRequested || startPending || currentIndex >= 0 || isHandingOver

    /** [isInUse] and not paused by the user (nor a paused hand-over): what keeps a neural model when the app is in the background. */
    val isPlayingOrStarting: Boolean
        get() = isInUse && !isPauseRequested && !isHandOverPaused

    /** A start that landed paused, a pause having come while it was on its way: nothing more is coming. */
    val isHeldPaused: Boolean
        get() = currentIndex >= 0 && isPauseRequested && !isStartingSentence

    /**
     * Next pressed while a start was coming (the chapter hand-over, or a [playFrom] under way):
     * that start moves one sentence on. Any start the user asks for drops it (RA-29 round 2).
     */
    private var skipOnStart = false

    /** A [playFrom] is under way and has not picked its sentence yet. */
    private var startPending = false
    private var showPlaybackNotification: Boolean = true
    internal var playbackInfo: TtsPlaybackInfo? = null
        private set
    private var systemVoiceIdentity: TtsSystemVoiceIdentity? = null
    private var sentencesFingerprint = ""
    private var generation: Int = 0
    private var chapterTimeline = TtsChapterTimeline.EMPTY
    private var preparedChapterSource: PreparedChapterSource = PreparedChapterSource.Unresolved
    private var preparedChapterSourceSettings: PreparedVoiceSettings? = null
    private val preparedAudioIndices = mutableSetOf<Int>()
    private var missingFileRecoveredAt = -1
    private var pendingSentenceProgress: Double? = null
    private var playbackOperationCorrelationId: String? = null

    private val heard = TtsHeardSentenceTracker()
    private val historyWriter = deviceVoiceHistory?.let { history ->
        TtsDeviceVoiceHistoryWriter(scope, history::recordFinishedSentence, listeningActivity)
    }

    // Set while startSentence synthesises its target and the old playlist
    // may still be playing; the old one must not advance past it.
    private var pendingStartToken: Int? = null

    private val readyFiles = mutableMapOf<Int, Path>()

    /** RA-2: each ready sentence's length, from its file; the player knows it only later. */
    private val readyDurationsMs = mutableMapOf<Int, Long>()

    /** RA-25: a ready prepared file's recorded priming, which the player skips. */
    private val readyPrimingUs = mutableMapOf<Int, Long>()
    private val readyLiveAudio = mutableMapOf<Int, TtsPreparedLiveAudioSave>()
    private val queuedSentenceIndices = linkedSetOf<Int>()

    /** long-sentence-parts-phones: a long live sentence made in parts: its texts, the parts made so far and the job making the rest. */
    private class MadeParts(val texts: List<String>) {
        val files = mutableListOf<Path>()
        val speechMs = mutableListOf<Long>()
        var job: Job? = null
        val complete: Boolean get() = files.size == texts.size
        fun startMs(k: Int): Long = speechMs.take(k).sum()
    }
    private val madeParts = mutableMapOf<Int, MadeParts>()

    /** How many parts of each queued part-made sentence the player has been given. */
    private val queuedParts = mutableMapOf<Int, Int>()
    private val fastVoices = FastVoices()
    private val prefetchJobs = mutableMapOf<Int, Job>()
    private var activeSynthesisJob: Job? = null

    private val _currentSentence = MutableStateFlow<TtsSentence?>(null)
    val currentSentence: StateFlow<TtsSentence?> = _currentSentence.asStateFlow()

    private val _sentenceCount = MutableStateFlow(0)
    val sentenceCount: StateFlow<Int> = _sentenceCount.asStateFlow()

    private val _currentSentenceDurationMs = MutableStateFlow(0L)
    val currentSentenceDurationMs: StateFlow<Long> = _currentSentenceDurationMs.asStateFlow()

    private val _playingPreparedVoiceId = MutableStateFlow<String?>(null)
    val playingPreparedVoiceId: StateFlow<String?> = _playingPreparedVoiceId.asStateFlow()

    private val _preparedReadLive = MutableStateFlow<PreparedReadLive?>(null)

    /** RA-15: the chapter's prepared audio no longer fits some of its sentences, which are read live; null when it all fits. */
    val preparedReadLive: StateFlow<PreparedReadLive?> = _preparedReadLive.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /**
     * Who asked for the voice that plays: the id of the Home Listen request whose hidden reader started it, null for the user's own
     * Play, another book or nobody (round 7). Set by a fresh start ([takePlayback]); a start of the same session (a speed change, the
     * next sentence, a chapter hand-over, a retry) goes through [playFrom] with no new owner and keeps it.
     */
    var playbackOwner: Long? = null
        private set

    // Owner ids are never reused in a process and they grow, so one number says which owners were cancelled: every id at or below the
    // highest revoked one (round 9: the set of the last 16 accepted an old Listen's late start again).
    private var highestRevokedOwner = 0L

    // Round 10: one number says which chapter hand-over is current. It grows when a hand-over opens and when anything that must stop the
    // next chapter happens (a cancel of the voice's Listen, a fresh start by anybody), so a start holding an older number is refused.
    // Round 11: it also grows wherever a hand-over ends or is cancelled: stopInternal (every stop, a switch of book, an error),
    // endChapterGap and markBookEnded. Every caller runs on the main thread (the engine's scope, the controller's, the keeper's and
    // the view models' are all Main.immediate), so a plain Long needs no lock.
    private var handOverGeneration = 0L

    /** A fresh start made for [owner] (null: the user or another book): false when that owner was revoked, and nothing may start. */
    internal fun takePlayback(owner: Long?): Boolean {
        val accepted = owner == null || owner > highestRevokedOwner
        TtsTrace.log("playback.owner", "owner" to owner, "accepted" to accepted, "highestRevoked" to highestRevokedOwner)
        if (!accepted) return false
        playbackOwner = owner
        handOverGeneration++
        return true
    }

    /** The token of the hand-over that is due now: taken when the chapter ends, checked by [takeHandOver] when the next chapter starts. */
    internal val handOverToken: Long get() = handOverGeneration

    /** The next chapter's start may go ahead only while [token] is still the current hand-over (round 10; round 9 item 4 used one flag). */
    internal fun takeHandOver(token: Long): Boolean = token == handOverGeneration

    /**
     * The token of the hand-over opened last, by a chapter's end or by [reopenHandOver]. Unlike [handOverToken] it does not move when a Stop
     * or a start ends that hand-over, so a start that reads it late is still refused (QA-BUG-1165).
     */
    internal var openedHandOverToken = 0L
        private set

    /** A chapter's end with the token of the hand-over it opened (round 12, hole A): the number is read when the chapter ends, not when a collector runs. */
    internal class ChapterEnd(val href: String?, val token: Long)

    /**
     * [owner] left (the user cancelled its Listen, another one replaced it): its voice stops when it is the one that plays, and any start
     * it still has in flight is refused. A voice with another owner, or none, is left alone.
     */
    fun revokePlayback(owner: Long) {
        highestRevokedOwner = maxOf(highestRevokedOwner, owner)
        TtsTrace.log("playback.revoke", "owner" to owner, "playing" to (playbackOwner == owner))
        if (playbackOwner != owner) return
        handOverGeneration++
        playbackOwner = null
        stop()
    }

    private val _isSessionRunning = MutableStateFlow(false)

    /**
     * Whether narration is running, which is not the same question as [isPlaying]: a slow
     * voice leaves gaps where the clip that was playing has ended and the next one is
     * still being synthesised, and for that second or two no audio is audible although
     * nothing was paused, stopped or finished (TTS-F26).
     *
     * True from an accepted start until [pause], [stop], a failure or the end of the
     * chapter, gaps included. Every decision about a running session — a settings change,
     * the play/pause button, the preview, the word speaker — asks this, not [isPlaying].
     */
    val isSessionRunning: StateFlow<Boolean> = _isSessionRunning.asStateFlow()

    private var pauseRevision = 0L
    internal val heldPauseRevision: Long? get() = pauseRevision.takeIf { isPauseRequested }

    /** The user asked for silence; only an explicit play or start lifts it. */
    private var isPauseRequested = false
        set(value) {
            if (value != field) pauseRevision++
            field = value
        }

    /** A sentence is on its way to the player: synthesis, then the play call. */
    private var isStartingSentence = false

    /** Audio has already been audible in this session, so a wait is a gap, not a start. */
    private var hasPlayedInSession = false

    /** QA-BUG-3003: how fast this voice makes speech, measured on live pieces; see [ReadAloudPacing]. */
    private val production = ProductionMeter()

    /** True while a start waits for a slow voice to get ahead: the pieces made meanwhile are queued by the start, not appended. */
    private var holdingFirstSound = false

    /** Milliseconds on a clock that only moves forward; a host test points it at its virtual time (QA-BUG-3003). */
    private val clockStart = TimeSource.Monotonic.markNow()
    internal var clockMs: () -> Long = { clockStart.elapsedNow().inWholeMilliseconds }

    /** Player intent survives buffering, but not a pause from any control surface. */
    private var playerPlayWhenReady = false

    /**
     * The player ran out of audio. It does not leave that state for a play call, and an
     * item appended behind it does not undo it either, so the engine has to start the
     * sentence again rather than wait for a player that will never move.
     */
    private var playerReachedEndOfQueue = false

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _playbackFailures = MutableSharedFlow<PlaybackFailure>(extraBufferCapacity = 4)
    val playbackFailures: SharedFlow<PlaybackFailure> = _playbackFailures.asSharedFlow()

    /** The chapter that ended, as the engine was given it ([TtsPlaybackInfo.chapterHref]). */
    private val _chapterCompleted = MutableSharedFlow<String?>(extraBufferCapacity = 1)
    val chapterCompleted: SharedFlow<String?> = _chapterCompleted.asSharedFlow()

    private val _chapterEnds = MutableSharedFlow<ChapterEnd>(extraBufferCapacity = 1)
    internal val chapterEnds: SharedFlow<ChapterEnd> = _chapterEnds.asSharedFlow()

    private val _handOverPlayRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Play on the media card in a hand-over paused with no start on its way: the reader starts the next chapter (F13c A). */
    val handOverPlayRequests: SharedFlow<Unit> = _handOverPlayRequests.asSharedFlow()
    /** Completes true on Play from the media card, lock screen or a headset (round 4, finding 7), false on anything that ends the hold. */
    private var heldForPlay: CompletableDeferred<Boolean>? = null

    /**
     * Nothing loaded, and a Play from the media card should be heard: the player's
     * play-when-ready drops (Media3 sends no change for Play on a player that is still
     * play-when-ready after its last clip). The answer is true for that Play, false when a
     * stop, a start or other audio ends the wait first (round 6, finding 3).
     */
    fun holdForPlay(): Deferred<Boolean> {
        endHold(played = false)
        // With no player no Play can reach the engine: the hold ends at once, as for a stop (round 7, finding 1b).
        if (currentIndex >= 0 || player == null) return CompletableDeferred(false)
        return CompletableDeferred<Boolean>().also { hold ->
            heldForPlay = hold
            player?.pause()
        }
    }

    /**
     * The hand-over token as it was at the last Play that ended a hold (QA-BUG-1167). The keeper's wait resumes a turn after the Play, so a
     * Stop in between would give it the new token if it read [handOverToken] then.
     */
    internal var handOverTokenAtPlay = 0L
        private set

    private fun endHold(played: Boolean) {
        if (played && heldForPlay != null) handOverTokenAtPlay = handOverGeneration
        heldForPlay?.complete(played)
        heldForPlay = null
    }

    /**
     * "End of ch." paused with the reader open (round 4, finding 7): a close then waits for Play
     * from the media card, which reads [ChapterEndPause.nextHref]. Held here so that every stop
     * and every start forgets it (round 6, finding 2).
     */
    var chapterEndPause: ChapterEndPause? = null

    /**
     * RA-34: the first sentences of the chapter after [chapterHref] in [bookUuid], or null; set
     * by the reader. Near a chapter's end they are made ahead, so the next chapter starts
     * without waiting for its first sentence.
     */
    /** Set while a book reads bilingually: after each sentence its translation is spoken. */
    var translationAudio: TranslationAudio? = null
        set(value) {
            field = value
            listenFallback.clear()
        }

    /** Listen translated: sentences whose translation did not come in time; they are read as they are, with no wait. */
    private val listenFallback = HashSet<Int>()

    /** The voice of the translation clip that is the sentence itself (Listen translated), or null. */
    private var listenClipVoiceId: String? = null

    /** With [translationAudio] set: speak only the translation (Listen translated), not the sentence and then it. */
    var translationOnly: Boolean = false

    /** Bilingual audio made from this engine's own sentence audio source. */
    fun translationAudioFor(
        scope: kotlinx.coroutines.CoroutineScope,
        translator: com.retro99.base.ui.translate.SentenceTranslator,
        from: String,
        to: String,
        voiceFor: suspend (String) -> TtsVoice?,
        onHint: (BilingualHint) -> Unit,
    ): TranslationAudio = SentenceTranslationAudio(scope, translator, audioGenerator, from, to, voiceFor, onHint)

    /** The player holds the translation clip of [currentIndex], not the sentence itself. */
    private var inTranslation = false

    /** A translation clip is being made; the original must not be started again by a Play meanwhile. */
    private var translationPending = false

    var nextChapterOpening: (suspend (bookUuid: String, chapterHref: String) -> List<String>?)? = null

    /** Makes the next chapter's opening ahead; ended when the reader leaves the chapter or stops (RA-34). */
    private var nextChapterAhead: Job? = null
    private var nextChapterAheadFrom: String? = null

    /** The opening's texts once known, and a result each sentence can wait for independently. */
    private var nextChapterAheadTexts: List<String>? = null
    private val nextChapterAheadAudio = mutableMapOf<String, CompletableDeferred<TtsSynthesisResult?>>()

    /** Sentences whose audio played to the end; not skipped or stopped ones. */
    private val _finishedSentences = MutableSharedFlow<TtsSentence>(extraBufferCapacity = 16)
    val finishedSentences: SharedFlow<TtsSentence> = _finishedSentences.asSharedFlow()

    @Volatile internal var onLiveAudioFinished: ((TtsPreparedLiveAudioSave) -> Unit)? = null

    private val playerListener = object : TtsEnginePlayerListener {
        override fun onItemTransition(mediaId: String?, isAutoAdvance: Boolean) {
            // Other audio took the shared player: its Play is not ours to answer, nor is End of ch.'s pause kept (round 7).
            if (mediaId != null && !mediaId.startsWith(TTS_MEDIA_ID_PREFIX)) {
                endHold(played = false)
                chapterEndPause = null
            }
            if (!acceptsPlayerCallbacks || (isAutoAdvance && !isSessionRunning.value)) return
            if (mediaId != null && !mediaId.startsWith(TTS_MEDIA_ID_PREFIX)) {
                detachForExternalPlayback()
                return
            }

            val index = mediaId?.let(::sentenceIndexForMediaId) ?: return
            heard.onTransition(index, isAutoAdvance)?.let(::emitFinished)
            // The next part of a sentence made in parts: the same sentence goes on (one started, one finished).
            if (isAutoAdvance && index == currentIndex && madeParts.containsKey(index)) return
            // The old playlist moving on mustn't steal the pending target.
            if (isAutoAdvance && pendingStartToken != null) return
            onSentenceStarted(index)
            if (isAutoAdvance && _isPlaying.value) traceAudible()
            // Bilingual was turned on while a gapless run was queued: this boundary is where it takes over,
            // so the sentence goes on alone and its translation follows.
            if (isAutoAdvance && translationAudio != null && !inTranslation && player?.hasNextItem() == true) {
                launchEngineStart { startSentence(index, continuous = true) }
            }
        }

        override fun onSeeked(positionMs: Long) {
            heard.onSeek(positionMs)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!acceptsPlayerCallbacks) return
            _isPlaying.value = isPlaying
            if (isPlaying) traceAudible() else if (!isPauseRequested && traceGapStartedAt < 0L) {
                traceGapStartedAt = TtsTrace.clock()
            }
            // Audio is audible: the start this session was waiting for has landed.
            if (isPlaying) {
                isStartingSentence = false
                hasPlayedInSession = true
                playerPlayWhenReady = true
            }
            updateSessionRunning()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean) {
            if (playWhenReady && currentIndex < 0 && heldForPlay != null) {
                // The player may still hold the ended chapter's last clip: silent until the next chapter starts.
                player?.pause()
                endHold(played = true)
            }
            // Play or Pause on the media card during the hand-over: the next chapter starts that way (RA-47).
            if (currentIndex < 0 && handOver.value != HandOver.NONE) {
                val resumed = playWhenReady && handOver.value == HandOver.PAUSED
                handOver.value = if (playWhenReady) HandOver.RUNNING else HandOver.PAUSED
                // The one pause flag the next chapter's start honours, however late in the gap it comes (F13c B).
                isPauseRequested = !playWhenReady
                updateSessionRunning()
                if (resumed) _handOverPlayRequests.tryEmit(Unit)
            }
            if (currentIndex < 0 || !acceptsPlayerCallbacks) return
            playerPlayWhenReady = playWhenReady
            // Play after a pause, from the notification, lock screen or a headset (RA-3).
            if (playWhenReady && isPauseRequested) underruns.resetFallingBehind(keepChapterOffer = true)
            isPauseRequested = !playWhenReady
            if (!playWhenReady) _isPlaying.value = false
            updateSessionRunning()
            // Play from the lock screen after the player ran out of audio, with nothing on
            // its way: the held sentence must start again, or the session waits for ever (D2).
            if (playWhenReady && playerReachedEndOfQueue && !isStartingSentence && !translationPending && !partsOutstanding(currentIndex)) {
                launchEngineStart { startSentence(currentIndex) }
            }
        }

        override fun onEnded() {
            // The queue was emptied by a skip: that is no sentence running out (QA-BUG-3037).
            if (droppingOldItem) return
            playerReachedEndOfQueue = true
            onSentenceCompleted()
        }

        override fun onReady() {
            if (!acceptsPlayerCallbacks) return
            val mediaItemIndex = player?.currentMediaId?.let(::sentenceIndexForMediaId)
            if (mediaItemIndex != null && mediaItemIndex != currentIndex) {
                onSentenceStarted(mediaItemIndex)
            }
            val playerDurationMs = player?.durationMs?.coerceAtLeast(0L) ?: 0L
            val clipVoice = listenClipVoiceId
            val durationMs = if (clipVoice != null) {
                // Listen translated: the clip is the sentence, at the speed its voice plays.
                val speed = TtsSpeechRate.playerSpeed(clipVoice, rate)
                if (speed == 1f || playerDurationMs <= 0L) playerDurationMs else scaledPreparedDuration(playerDurationMs, speed)
            } else {
                readyDurationsMs[currentIndex] ?: playbackDurationMs(currentIndex, playerDurationMs)
            }
            // Bilingual: the player holds a translation clip, its length is not the sentence's (timeline, lock screen).
            if (currentIndex >= 0 && durationMs > 0L && (!inTranslation || clipVoice != null)) {
                updateSentenceDuration(currentIndex, durationMs)
            }
            val startProgress = pendingSentenceProgress
            pendingSentenceProgress = null
            // The seek is in the clip's own time; durationMs is the length heard at the player's speed (F20b).
            val clipMs = playerDurationMs.takeIf { it > 0L } ?: durationMs
            if (startProgress != null && startProgress > 0.0 && clipMs > 0L) {
                val seekMs = (clipMs * startProgress).toLong()
                TtsTrace.log("audio.seek", "idx" to currentIndex, "progress" to startProgress, "ms" to seekMs, "clipMs" to clipMs, "shownMs" to durationMs)
                player?.seekTo(seekMs)
            }
            _isLoading.value = false
        }

        override fun onPlayerGone() {
            abandonPlayer()
        }

        override fun onError(error: Throwable) {
            if (!acceptsPlayerCallbacks) return
            // "Prepare again" or Delete can remove prepared files the playlist already holds
            // (review 5.2): find the chapter's audio again and read on, once per sentence.
            if (error.isMissingFile() && currentIndex >= 0 && missingFileRecoveredAt != currentIndex) {
                missingFileRecoveredAt = currentIndex
                runCatching { Logger.w(error, tag = TAG) { "A queued sentence file is gone; finding the chapter's audio again" } }
                refreshPreparedChapterSource()
                return
            }
            _playbackFailures.tryEmit(
                PlaybackFailure(
                    correlationId = playbackOperationCorrelationId,
                    reasonCode = TtsPlaybackFailureReason.PLAYER_ERROR,
                    error = error,
                ),
            )
            stopInternal()
        }
    }

    init {
        scope.launch {
            combine(_isSessionRunning, _isPlaying, _currentSentence, handOver) { running, audible, sentence, gap ->
                // The hand-over keeps the media card and the service: a held sentence, buffering (RA-47).
                Triple(running || gap == HandOver.RUNNING, audible, sentence != null || gap != HandOver.NONE)
            }.distinctUntilChanged().collect { (running, audible, holds) ->
                mediaSession.updateSessionState(running, audible, holds)
            }
        }
        scope.launch {
            mediaSession.nextSentenceRequests.collect {
                skipToNextSentence()
            }
        }
        scope.launch {
            mediaSession.previousSentenceRequests.collect {
                skipToPreviousSentence()
            }
        }
        scope.launch {
            mediaSession.chapterPositionRequests.collect { positionMs ->
                seekToChapterPosition(positionMs)
            }
        }
        // A headset, Bluetooth or media-key Stop is the in-app Stop: the player's own stop is not read as one (QA-BUG-1192).
        scope.launch {
            mediaSession.stopRequests.collect { stop() }
        }
    }

    fun availableVoices(): List<TtsVoice> = synthesizer.availableVoices()

    fun defaultVoice(): TtsVoice? = synthesizer.defaultVoice()

    val currentSentenceIndex: Int
        get() = currentIndex

    /** The chapter being read, as [setPlaybackInfo] named it. */
    val chapterHref: String?
        get() = playbackInfo?.chapterHref

    /** The sentences the engine was last given. */
    val loadedSentences: List<TtsSentence>
        get() = sentences

    /** The book the engine was last given ([setPlaybackInfo]), playing or not. */
    val bookUuid: String?
        get() = playbackInfo?.bookUuid

    /** A chapter read to its end and the next not started yet: any stop or start clears it. */
    val isBetweenChapters: Boolean
        get() = chapterGapOpen && endedChapter && currentIndex < 0

    fun isPlayingBook(bookUuid: String): Boolean =
        playbackInfo?.bookUuid == bookUuid && currentIndex >= 0

    /** Reading [bookUuid] or between two of its chapters: a delete or a sign-out ends either (F13c C). */
    fun isPlayingOrHandingOverBook(bookUuid: String): Boolean =
        isPlayingBook(bookUuid) || (playbackInfo?.bookUuid == bookUuid && currentIndex < 0 && isHandingOver)

    fun stopIfPlayingAnotherBook(bookUuid: String) {
        val activeBookUuid = playbackInfo?.bookUuid ?: return
        if (activeBookUuid != bookUuid) chapterEndPause = null
        // Between its chapters too: another book's reader takes nothing of it (round 3).
        if (activeBookUuid != bookUuid && (currentIndex >= 0 || isBetweenChapters || isHandingOver)) {
            val holdsOldBook = player?.currentMediaId?.startsWith("$TTS_MEDIA_ID_PREFIX$activeBookUuid:") == true
            if (!ownsPlayer && !holdsOldBook) releaseCurrentPlayer(stopSharedPlayer = false)
            stopInternal()
        }
    }

    /** Play retries a chapter the hand-over could not load: the session shows reading while it loads (F13b 4). */
    fun reopenHandOver() {
        if (currentIndex < 0) {
            handOverGeneration++
            openedHandOverToken = handOverGeneration
            handOver.value = HandOver.RUNNING
        }
    }

    /** As [endChapterGap], only while [token] is still the current hand-over: one that somebody else opened since is left alone (round 12, hole B). */
    internal fun endChapterGap(token: Long) {
        if (takeHandOver(token)) endChapterGap()
    }

    /** A chapter hand-over ended without starting the next chapter: no longer between chapters. */
    fun endChapterGap() {
        // The book's end outlives it: Previous still reads the last sentence again (RA-7, RA-29; round 6, finding 1).
        if (currentIndex < 0 && !bookEnded) endedChapter = false
        chapterGapOpen = false
        handOverGeneration++
        handOver.value = HandOver.NONE
    }

    fun setPlaybackInfo(info: TtsPlaybackInfo) {
        val previous = playbackInfo
        val bookChanged = previous != null && (previous.serverId != info.serverId || previous.bookUuid != info.bookUuid)
        if (bookChanged) { underruns.reset(); production.reset() }
        if (previous != null && (bookChanged || previous.chapterHref != info.chapterHref)) {
            if (!bookChanged) underruns.startNextChapter()
            preparedChapterSourceSettings = null
            _playingPreparedVoiceId.value = null
        }
        playbackInfo = info
    }

    /** Re-reads the chapter note after the user changes its per-chapter choice. */
    internal fun refreshPreparedChapterSource() {
        val wasPaused = isPauseRequested
        preparedChapterSourceSettings = null
        dropParts(all = true)
        readyFiles.clear(); ownEndpointFailures.clear(); releaseJoinedPins()
        readyDurationsMs.clear()
        readyPrimingUs.clear()
        readyLiveAudio.clear()
        preparedAudioIndices.clear()
        cancelPrefetch()
        player?.stop()
        if (currentIndex >= 0) {
            val index = currentIndex
            launchEngineStart {
                playFrom(index, voiceId, rate, pitch, completeChapterOnEnd)
                if (wasPaused) pause()
            }
        }
    }

    internal fun isChapterActive(id: PreparedChapterId): Boolean {
        val info = playbackInfo ?: return false
        return currentIndex >= 0 && info.serverId == id.serverId.orEmpty() &&
            info.bookUuid == id.bookId && info.chapterHref == id.chapterHref
    }

    internal fun currentlyPlayingChapter(): PreparedChapterId? {
        val info = playbackInfo ?: return null
        val href = info.chapterHref ?: return null
        return PreparedChapterId(info.bookUuid, info.serverId, href).takeIf { currentIndex >= 0 }
    }

    fun setPlaybackOperationCorrelationId(correlationId: String) {
        playbackOperationCorrelationId = correlationId
    }

    fun setSentences(list: List<TtsSentence>) {
        generation++
        translationAudio?.clear()
        // RA-34: the chapter made ahead keeps what was made for it; any other chapter drops it.
        val aheadTexts = nextChapterAheadTexts
        if (aheadTexts != null && list.take(aheadTexts.size).map { sentence -> sentence.text } == aheadTexts) {
            nextChapterAheadFrom = null
        } else {
            dropNextChapterAhead()
        }
        endedChapter = false
        chapterGapOpen = false
        bookEnded = false
        pendingStartToken = null
        heard.reset()
        sentences = list
        sentencesFingerprint = sentenceFingerprint(list)
        castPieces = null
        castPiecesFor = null
        liveKeys = null
        _sentenceCount.value = list.size
        currentIndex = -1
        missingFileRecoveredAt = -1
        chapterTimeline = TtsChapterTimeline.EMPTY
        preparedChapterSource = PreparedChapterSource.Unresolved
        preparedChapterSourceSettings = null
        preparedAudioIndices.clear()
        _playingPreparedVoiceId.value = null
        _preparedReadLive.value = null
        pendingSentenceProgress = null
        dropParts(all = true)
        readyFiles.clear(); ownEndpointFailures.clear(); releaseJoinedPins()
        readyDurationsMs.clear()
        readyPrimingUs.clear()
        readyLiveAudio.clear()
        queuedSentenceIndices.clear()
        cancelPrefetch()
        cancelActiveSynthesis()
        // The hand-over's next chapter replaces the items when it starts: emptied now, the card would go (RA-47).
        if (handOver.value == HandOver.NONE) {
            player?.run {
                stop()
                clearItems()
            }
        }
        _isPlaying.value = false
        _isLoading.value = false
        _currentSentence.value = null
        _currentSentenceDurationMs.value = 0L
        clearSessionState()
    }

    /** True when the start ran; false when a Stop outdated the hand-over it belongs to and it was refused. */
    suspend fun playFrom(
        index: Int,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        completeChapterOnEnd: Boolean = true,
        showPlaybackNotification: Boolean = this.showPlaybackNotification,
        // The chapter hand-over's own start: a Next pressed in the hand-over moves it on.
        handOver: Boolean = false,
        // QA-BUG-1189: the token of the hand-over this start belongs to, as its caller took it (by default the one now, at the call).
        // A Stop that lands while the start still does its first work (the prepared-audio lookup suspends) outdates it, and the start ends.
        handOverToken: Long? = if (handOver) handOverGeneration else null,
    ): Boolean {
        if (!handOver) skipOnStart = false
        if (sentences.isEmpty()) return true
        if (handOverToken != null && !takeHandOver(handOverToken)) return refusedHandOverStart("entry")
        dropNextChapterAheadOnMove(index)
        // Paused in the hand-over: the next chapter waits, ready and silent, for Play (RA-47).
        val keepPaused = handOver && this.handOver.value == HandOver.PAUSED
        startPending = true
        try {
            return startFrom(index, voiceId, rate, pitch, completeChapterOnEnd, showPlaybackNotification, keepPaused, handOverToken)
        } finally {
            startPending = false
        }
    }

    private suspend fun startFrom(
        index: Int,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        completeChapterOnEnd: Boolean,
        showPlaybackNotification: Boolean,
        keepPaused: Boolean = false,
        handOverToken: Long? = null,
    ): Boolean {
        // An explicit start, so whatever the user paused earlier no longer holds.
        isPauseRequested = keepPaused
        endHold(played = false)
        val effectiveRate = TtsSpeechRate.coerce(rate)
        val playbackTargetChanged =
            this.showPlaybackNotification != showPlaybackNotification
        if (playbackTargetChanged) {
            releaseCurrentPlayer(stopSharedPlayer = true)
        }

        val nextSourceSettings = PreparedVoiceSettings(
            voiceId = voiceId,
            modelVersion = runCatching { synthesizer.activeModelVersion(voiceId) }.getOrNull(),
            rate = effectiveRate,
            pitch = pitch,
        )
        val sourceSettingsChanged = preparedChapterSourceSettings != nextSourceSettings
        val sourceWasPreparedOther = preparedChapterSource is PreparedChapterSource.PreparedOther
        val synthesisConfigChanged =
            this.voiceId != voiceId ||
                    this.rate != effectiveRate ||
                    (voiceId.neuralVoicePackage() == null && this.pitch != pitch)
        if (synthesisConfigChanged || (sourceSettingsChanged && sourceWasPreparedOther)) {
            generation++
            // RA-3 review: the waits so far were for another voice or rate.
            underruns.resetFallingBehind()
            production.reset()
            dropParts(all = true)
            readyFiles.clear(); ownEndpointFailures.clear(); releaseJoinedPins()
            readyDurationsMs.clear()
            readyPrimingUs.clear()
            readyLiveAudio.clear()
            preparedAudioIndices.clear()
            // Translation clips were spoken at the old rate and pitch.
            translationAudio?.clear()
            dropNextChapterAhead()
            cancelPrefetch()
            cancelActiveSynthesis()
            player?.stop()
        }
        this.voiceId = voiceId
        this.rate = effectiveRate
        this.pitch = pitch
        systemVoiceIdentity = if (voiceId.neuralVoicePackage() == null) {
            synthesizer.resolveSystemVoiceIdentity(voiceId)
        } else {
            null
        }
        this.completeChapterOnEnd = completeChapterOnEnd
        this.showPlaybackNotification = showPlaybackNotification
        if (synthesisConfigChanged || (sourceSettingsChanged && sourceWasPreparedOther) || chapterTimeline.isEmpty) {
            chapterTimeline = TtsChapterTimeline.estimate(sentences, effectiveRate)
        }
        loadCastPieces(voiceId)
        if (sourceSettingsChanged || preparedChapterSource is PreparedChapterSource.Unresolved) {
            resolvePreparedChapterSource(nextSourceSettings)
        }
        // The work above suspends (model version, prepared-audio lookup): a Stop, a revoke or a fresh start in it ends this hand-over's start.
        if (handOverToken != null && !takeHandOver(handOverToken)) return refusedHandOverStart("before-sentence")
        val start = if (skipOnStart) index + 1 else index
        skipOnStart = false
        startPending = false
        startSentence(start.coerceIn(0, sentences.lastIndex))
        return true
    }

    /** False: the caller's attempt must end (QA-BUG-1191), as it does when [takeHandOver] refuses it. */
    private fun refusedHandOverStart(at: String): Boolean {
        TtsTrace.log("handover.refused", "at" to at, "ch" to playbackInfo?.chapterHref)
        return false
    }

    private suspend fun resolvePreparedChapterSource(current: PreparedVoiceSettings) {
        val info = playbackInfo
        val href = info?.chapterHref
        val prepared = if (info != null && href != null) {
            val candidate = try {
                audioGenerator.preparedChapterForPlayback(
                    bookId = info.bookUuid,
                    serverId = info.serverId,
                    chapterHref = href,
                    texts = SpokenTexts.forChapter(info.bookUuid, sentences),
                    language = info.bookLanguage,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            candidate?.takeIf { chapter ->
                chapter.bookId == info.bookUuid && chapter.serverId == info.serverId && chapter.chapterHref == href &&
                    chapter.keys.size == sentences.size && chapter.durationsMs.size == sentences.size &&
                    chapter.keys.indices.all { index -> chapter.keys[index] == null || chapter.durationsMs[index] > 0L }
            }
        } else {
            null
        }

        val anotherVoice = prepared != null && prepared.voiceId.orEmpty() != current.voiceId.orEmpty()
        // RA-15: sentence by sentence only in the voice being read; in another voice the chapter would
        // switch voices sentence by sentence, so any changed sentence reads it all live, as before.
        val wholeChapterLive = prepared != null && !(anotherVoice && prepared.readLive) &&
            (prepared.unmatched == sentences.size || (anotherVoice && prepared.unmatched > 0))
        _preparedReadLive.value = when {
            prepared == null || (anotherVoice && prepared.readLive) -> null
            wholeChapterLive -> PreparedReadLive(sentences = sentences.size, of = sentences.size)
            prepared.unmatched > 0 -> PreparedReadLive(sentences = prepared.unmatched, of = sentences.size)
            else -> null
        }
        preparedChapterSource = when {
            prepared == null || wholeChapterLive -> PreparedChapterSource.Live
            // RA-56: Exact only when its audio was made at the rate live synthesis would use now.
            prepared.settings().matches(current) &&
                prepared.synthesisRate.hundredths() == TtsSpeechRate.synthesisRate(current.voiceId, current.rate).hundredths() ->
                PreparedChapterSource.Exact
            anotherVoice && prepared.readLive -> PreparedChapterSource.Live
            else -> {
                val speed = preparedPlaybackSpeed(prepared.synthesisRate, current.rate)
                val playerPitch = preparedPlaybackPitch(
                    savedVoiceIsNeural = prepared.voiceId.neuralVoicePackage() != null,
                    savedPitch = prepared.pitch,
                    currentPitch = current.pitch,
                )
                chapterTimeline = if (prepared.unmatched == 0) {
                    preparedPlaybackTimeline(prepared.durationsMs, speed)
                } else {
                    // Sentences read live keep their estimate until made.
                    prepared.durationsMs.foldIndexed(chapterTimeline) { index, timeline, durationMs ->
                        if (durationMs > 0L) timeline.withSentenceDuration(index, scaledPreparedDuration(durationMs, speed)) else timeline
                    }
                }
                PreparedChapterSource.PreparedOther(
                    chapter = prepared,
                    speed = speed,
                    pitch = playerPitch,
                    anotherVoice = anotherVoice,
                )
            }
        }
        preparedChapterSourceSettings = current
        // RA-3 review: prepared audio does not wait for synthesis, so it starts keeping up.
        if (preparedChapterSource != PreparedChapterSource.Live) underruns.resetFallingBehind()
        preparedAudioIndices.clear()
        _playingPreparedVoiceId.value = null
        val preparedOther = preparedChapterSource as? PreparedChapterSource.PreparedOther
        val sourceName = when (preparedChapterSource) {
            PreparedChapterSource.Exact -> "exact"
            PreparedChapterSource.Live, PreparedChapterSource.Unresolved -> "live"
            is PreparedChapterSource.PreparedOther -> "prepared-other"
        }
        val logVoice = if (preparedOther != null) preparedOther.chapter.voiceId else current.voiceId
        val logSpeed = preparedOther?.speed ?: TtsSpeechRate.playerSpeed(current.voiceId, current.rate)
        val logPitch = preparedOther?.pitch ?: currentPlaybackPitch()
        runCatching { Logger.i(tag = TAG) { preparedPlaybackSourceLogLine(sourceName, logVoice, logSpeed, logPitch) } }
        _preparedReadLive.value?.let { live ->
            runCatching { Logger.w(tag = TAG) { "Prepared chapter split differs: ${live.sentences} of ${live.of} sentences read live" } }
        }
    }

    private fun TtsPreparedChapterPlayback.settings() =
        PreparedVoiceSettings(voiceId, modelVersion, rate, pitch)

    private fun Float.hundredths(): Int = (this * 100).toInt()

    private fun PreparedVoiceSettings.matches(other: PreparedVoiceSettings): Boolean =
        voiceId.orEmpty() == other.voiceId.orEmpty() && modelVersion.orEmpty() == other.modelVersion.orEmpty() &&
            (rate * 100).toInt() == (other.rate * 100).toInt() &&
            (pitch * 100).toInt() == (other.pitch * 100).toInt()

    private fun currentPlaybackPitch(): Float = if (voiceId.neuralVoicePackage() != null) {
        pitch.coerceIn(MIN_PLAYBACK_PITCH, MAX_PLAYBACK_PITCH)
    } else {
        DEFAULT_PLAYBACK_PITCH
    }

    /**
     * Silence until an explicit play. A pause inside a synthesis gap also stops the
     * sentence being made from starting when it arrives (TTS-F26).
     */
    fun pause() {
        if (currentIndex < 0 && handOver.value == HandOver.RUNNING) handOver.value = HandOver.PAUSED
        if (traceGapStartedAt >= 0L) {
            TtsTrace.log("audio.gap", "ch" to playbackInfo?.chapterHref, "idx" to currentIndex, "ms" to TtsTrace.clock() - traceGapStartedAt, "why" to "paused-in-gap")
            traceGapStartedAt = -1L
        }
        isPauseRequested = true
        updateSessionRunning()
        player?.pause()
    }

    internal val sessionRate: Float get() = rate
    internal var takeListeningChapterSleep: (() -> Boolean)? = null
    private var listeningRateChange: Job? = null

    internal fun setListeningRate(session: ListeningSession, speed: Float): Boolean {
        val info = playbackInfo ?: return false
        if (ListeningSession(info.serverId, info.bookUuid, info.bookType, ListeningSource.ReadAloud) != session) return false
        if (currentIndex < 0) {
            if (!isBetweenChapters && chapterEndPause == null) return false
            rate = TtsSpeechRate.coerce(speed)
            return true
        }
        val index = currentIndex
        val token = handOverToken
        listeningRateChange?.cancel()
        listeningRateChange = launchEngineStart {
            if (takeHandOver(token)) {
                startFrom(index, voiceId, speed, pitch, completeChapterOnEnd, showPlaybackNotification,
                    keepPaused = isPauseRequested, handOverToken = token)
            }
        }
        return true
    }

    /** The sleep timer's fade; it holds for sentences and players still to come. */
    fun setVolume(value: Float) {
        volume = value
        player?.setVolume(value)
    }

    /**
     * A start was cancelled or took too long (B2): the sentence being made is dropped, the
     * place is kept, and the engine waits paused, so the next [resume] makes that sentence
     * again from its start. The start's coroutine may already be cancelled mid-synthesis.
     */
    fun pauseAbandoningStart() {
        generation++
        pendingStartToken = null
        cancelActiveSynthesis()
        isStartingSentence = false
        // Whatever the player holds is not the sentence that was being made.
        playerReachedEndOfQueue = true
        _isLoading.value = false
        pause()
    }

    fun resume() {
        if (currentIndex < 0) {
            if (handOver.value == HandOver.PAUSED) {
                handOver.value = HandOver.RUNNING
                isPauseRequested = false
                updateSessionRunning()
            }
            return
        }
        // RA-3 review: Play starts the falling-behind line afresh.
        underruns.resetFallingBehind(keepChapterOffer = true)
        isPauseRequested = false
        updateSessionRunning()
        // A sentence already on its way plays itself now the pause is lifted.
        if (isStartingSentence) return
        // So does a translation clip still being made: it must not be replaced by the original again.
        if (translationPending) {
            isStartingSentence = true
            updateSessionRunning()
            return
        }
        val playbackPlayer = player
        // Waiting for the next part of this sentence: it plays itself when the part is made (starting again would say the parts twice).
        if (playbackPlayer != null && playerReachedEndOfQueue && partsOutstanding(currentIndex)) return
        if (playbackPlayer == null || playerReachedEndOfQueue) {
            // The player ran out of audio and will not move for a play call; the
            // sentence is started again, from the clip that was already made.
            launchEngineStart { startSentence(currentIndex) }
            return
        }
        // The explicit resume owns the next playing callback, before audio is audible.
        isStartingSentence = true
        updateSessionRunning()
        playbackPlayer.play()
    }

    fun stop(keepPreparationOfferAnswer: Boolean = false) {
        // With nothing loaded there is no session to end, so this stop must not take the
        // media service down: it is the locator move a completed chapter causes, which
        // reaches the controller before the next chapter starts, and a service stopped
        // here would have to be started again from the background, which the system
        // refuses to promote (TTS-F30). A stop with a sentence loaded is the user really
        // stopping, and still lets the service go.
        // The stop that follows the book's end must not forget it: Previous then still reads
        // the last sentence again and Next still stays put (RA-29).
        val ended = currentIndex < 0 && endedChapter
        // Nor the Next pressed in the hand-over: this is its locator move, not the user (RA-29 round 2).
        val heldNext = currentIndex < 0 && skipOnStart
        // The page move of a hand-over never stops the engine (the controller checks isHandingOver): any stop is a real one.
        dropNextChapterAhead()
        // A stop in the hand-over is the user's or an orphaned gap's: the service goes too (F13b 1).
        // The next chapter's start may already be on its way: stopInternal bumps the token it holds (QA-BUG-1111).
        val keepsPlayer = currentIndex < 0 && handOver.value == HandOver.NONE
        stopInternal(keepSharedPlayer = keepsPlayer, keepPreparationOfferAnswer = keepPreparationOfferAnswer)
        if (keepsPlayer) underruns.reset(keepOfferAnswer = keepPreparationOfferAnswer)
        endedChapter = ended
        chapterGapOpen = false
        skipOnStart = heldNext
    }

    /**
     * The chapter hand-over found no later chapter with text to read: the chapter that ended was
     * the book's last, though files without text follow it (RA-29 round 2). Next then stays put.
     */
    fun markBookEnded() {
        if (currentIndex >= 0) return
        bookEnded = true
        underruns.reset()
        skipOnStart = false
        chapterGapOpen = false
        handOverGeneration++
        handOver.value = HandOver.NONE
        bookEndedIn = playbackInfo?.chapterHref?.let { playbackInfo?.bookUuid to it }
    }

    fun skipToNextSentence() {
        if (currentIndex < 0) {
            // At the book's end Next stays put (RA-29). While a start is coming (the chapter
            // hand-over, a start under way) it moves that start one sentence on. With reading
            // stopped nothing is coming, and Next does nothing (RA-29 round 2).
            if (startPending || (endedChapter && !bookEnded)) skipOnStart = true
            return
        }
        val next = currentIndex + 1
        if (next > sentences.lastIndex) {
            if (currentIndex == sentences.lastIndex && completeChapterOnEnd) completeChapter()
            return
        }
        launchEngineStart {
            playFrom(next, voiceId, rate, pitch, completeChapterOnEnd)
        }
    }

    fun skipToPreviousSentence() {
        // After the end of a chapter (the book's last one, when no next chapter took over)
        // the notification's Previous moves back to the last sentence and reads on.
        val previous = if (currentIndex < 0 && endedChapter) sentences.lastIndex else if (inTranslation && listenClipVoiceId == null) currentIndex else currentIndex - 1
        if (previous < 0) return
        skipOnStart = false
        launchEngineStart {
            playFrom(previous, voiceId, rate, pitch, completeChapterOnEnd)
        }
    }

    /**
     * Starts a sentence the user did not ask for: auto-advance, a skip, a seek. There is
     * no playback attempt waiting on it, so a failure must be reported rather than
     * thrown: the engine's scope has no exception handler, and an uncaught throw here
     * killed the app (TTS-F01) and reported nothing (TTS-F02).
     *
     * A user request keeps going through [playFrom] directly, so
     * `AndroidTtsController.requestPlayback` still sees [TtsPlaybackStartException] and
     * still produces exactly one outcome for it.
     */
    private fun launchEngineStart(start: suspend () -> Unit): Job {
        // The session is running from here, through the gap this start has to cross.
        isStartingSentence = true
        updateSessionRunning()
        return scope.launch {
            try {
                start()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportStartFailure(error)
            }
        }
    }

    private fun reportStartFailure(error: Exception) {
        val reasonCode = (error as? TtsPlaybackStartException)?.reasonCode
            ?: TtsPlaybackFailureReason.UNEXPECTED_ERROR
        stopInternal()
        _playbackFailures.tryEmit(
            PlaybackFailure(
                correlationId = playbackOperationCorrelationId,
                reasonCode = reasonCode,
                error = error,
            ),
        )
    }

    /** True while [dropOldItem] empties the player's queue: its end-of-queue callback is not a sentence ending. */
    private var droppingOldItem = false

    /**
     * A start the listener asked for (Next, Previous, a seek, a tap): what plays now stops at once, and the old queue is gone, so
     * nothing of the old sentence is heard and no part of the new one is appended behind it while it is made (QA-BUG-3037).
     */
    private fun dropOldItem() {
        val current = player?.takeIf { it.itemCount > 0 } ?: return
        TtsTrace.log("skip.drop", "old" to current.currentMediaId, "new" to currentIndex)
        heard.reset()
        droppingOldItem = true
        try {
            current.clearItems()
        } finally {
            droppingOldItem = false
        }
        playerReachedEndOfQueue = false
        queuedSentenceIndices.clear()
        queuedParts.clear()
    }

    private suspend fun startSentence(
        index: Int,
        sentenceProgress: Double = 0.0,
        continuous: Boolean = false,
    ) {
        val sentence = sentences.getOrNull(index)
        if (sentence == null) {
            stopInternal()
            return
        }

        val token = ++generation
        inTranslation = false
        listenClipVoiceId = null
        pendingStartToken = token
        handOver.value = HandOver.NONE
        bookEnded = false
        chapterEndPause = null
        isStartingSentence = true
        updateSessionRunning()
        cancelActiveSynthesis()
        cancelPrefetch(exceptIndex = index)
        currentIndex = index
        if (!continuous) dropOldItem()
        tracedAudioIndex = -1
        // Only a start with nothing audible yet is "preparing". A gap inside a running
        // session is not: the UI disables the play/pause button while this is true, which
        // left it dead for a second or two every sentence of a slow voice (TTS-F26).
        _isLoading.value = !hasPlayedInSession
        _currentSentenceDurationMs.value = 0L
        _currentSentence.value = sentence

        val synthesisJob = currentCoroutineContext()[Job]
        activeSynthesisJob = synthesisJob
        // Listen translated: only the translation is spoken; without one the sentence is read as it is.
        if (translationOnly && translationAudio != null) {
            val spoken = try {
                playTranslationOnly(sentence, token, sentenceProgress)
            } finally {
                if (activeSynthesisJob === synthesisJob) activeSynthesisJob = null
            }
            if (spoken || token != generation) return
            activeSynthesisJob = synthesisJob
        }
        val file = try {
            getOrSynthesize(index, continuous)?.also { if (!(continuous && hasPlayedInSession)) holdForSlowVoice(index, token) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (token != generation) return
            stopInternal()
            throw error as? TtsPlaybackStartException ?: TtsPlaybackStartException(
                reasonCode = synthesisFailureReason(voiceId, ownEndpointFailures[index]),
                cause = error,
            )
        } finally {
            if (activeSynthesisJob === synthesisJob) {
                activeSynthesisJob = null
            }
        }
        if (token != generation) return

        if (file == null) {
            stopInternal()
            throw TtsPlaybackStartException(synthesisFailureReason(voiceId, ownEndpointFailures[index]))
        }

        val playbackPlayer = ensurePlayer()
        if (playbackPlayer == null) {
            stopInternal()
            throw TtsPlaybackStartException(TtsPlaybackFailureReason.PLAYER_UNAVAILABLE)
        }
        if (token != generation) return

        val (speed, playerPitch) = playbackParametersFor(index)
        playbackPlayer.setPlaybackParameters(speed = speed, pitch = playerPitch)
        // A sentence made in parts starts again from its first part: a place inside it is in the sentence's time, not a part's.
        val startProgress = if (madeParts.containsKey(index)) 0.0 else sentenceProgress
        pendingSentenceProgress = startProgress.coerceIn(0.0, 1.0)
        queuedSentenceIndices.clear()
        queuedParts.clear()
        val playlist = buildPlaylist(index)
        if (pendingStartToken == token) pendingStartToken = null
        heard.onPlaylistStarted(index, startProgress)
        playbackPlayer.setItems(playlist)
        playerReachedEndOfQueue = false
        playbackPlayer.prepare()
        if (isPauseRequested) {
            // Paused while this sentence was being made: it waits, prepared and silent,
            // for the play press (TTS-F26).
            isStartingSentence = false
            updateSessionRunning()
            _isLoading.value = false
        } else {
            playbackPlayer.play()
        }
        prefetch(index + 1)
    }

    /**
     * QA-BUG-3003: the first piece is ready; on a voice that makes speech slower than the pieces ahead play, wait here, where the
     * app already shows it is preparing, so a long piece ahead is made before the speech reaches it. Ends at once on Stop (the
     * job is cancelled or the token moves) and on Pause; never longer than [ReadAloudPacing.HOLD_CAP_SEC].
     */
    private suspend fun holdForSlowVoice(index: Int, token: Int) {
        if (translationAudio != null || isPauseRequested || production.rate == null) return
        holdingFirstSound = true
        try {
            prefetch(index + 1)
            val made = madeParts[index]
            val firstSec = (made?.speechMs?.firstOrNull()?.let { playbackDurationMs(index, it) } ?: readyDurationsMs[index] ?: 0L) / 1000.0
            val plan = FirstSoundHold()
            var seen = -1
            var readySeen = -1
            // Decided now and again each time a piece is finished: the estimate improves, so the wait may shrink or grow (send-back 1).
            while (token == generation && !isPauseRequested) {
                // Also when a piece became ready without being measured (answered from the cache): the wait for a reading may end.
                val readyNow = readyFiles.size + (made?.files?.size ?: 0)
                if (seen != production.made || readySeen != readyNow) {
                    seen = production.made
                    readySeen = readyNow
                    // The parts of the held sentence not made yet, then the sentences ahead (their parts when they will be cut).
                    val ahead = made?.let { m -> m.texts.drop(m.files.size).map(::partPiece) }.orEmpty() +
                        lookaheadAt(index + 1).flatMapIndexed { n, piece ->
                            val ahead = if (piece.ready || translationAudio != null) null else partsOf(index + 1 + n, SpokenTexts.spoken(playbackInfo?.bookUuid, sentences[index + 1 + n].text)).takeIf { it.size > 1 }
                            ahead?.map(::partPiece) ?: listOf(piece)
                        }
                    plan.decide(clockMs(), firstSec, ahead, production.workSlope, playerSpeed(), production.settled)
                    TtsTrace.log("pacing.hold", "idx" to index, "rate" to production.rate, "settled" to production.settled, "firstMs" to (firstSec * 1000).toLong(), "ahead" to ahead.size, "made" to seen, "holdMs" to plan.deadlineMs - clockMs())
                }
                val left = plan.deadlineMs - clockMs()
                if (left <= 0L) break
                delay(minOf(left, HOLD_SLICE_MS))
            }
        } finally {
            holdingFirstSound = false
        }
    }

    /** One part to be made, as the hold sees it: its estimated speech in heard time. */
    private fun partPiece(text: String): PacingPiece {
        val chars = text.count { !it.isWhitespace() }
        val ms = production.estimateSpeechMs(chars) ?: (chars * (production.msPerChar ?: ReadAloudPacing.DEFAULT_MS_PER_CHAR)).toLong()
        return PacingPiece(ms / playerSpeed() / 1000.0)
    }

    /** How much faster than made the player plays a clip (above 1 only when the voice's own rate is capped). */
    private fun playerSpeed(): Double = TtsSpeechRate.playerSpeed(voiceId, rate).toDouble()

    private suspend fun ensurePlayer(): TtsEnginePlayer? {
        return if (showPlaybackNotification) {
            ensureNotificationPlayer()
        } else {
            ensureLocalPlayer()
        }
    }

    private suspend fun ensureNotificationPlayer(): TtsEnginePlayer? {
        val servicePlayer = playerProvider.notificationPlayer() ?: return null

        attachPlayer(servicePlayer, ownsPlayer = false)
        val info = playbackInfo
        mediaSession.prepare(
            bookTitle = info?.bookTitle ?: DEFAULT_BOOK_TITLE,
            chapterTitle = info?.chapterTitleAt(currentIndex),
            coverArtwork = info?.coverArtwork,
        )
        mediaSession.updateTimeline(
            chapterTimeline = chapterTimeline,
            sentenceIndex = currentIndex,
        )
        if (info != null) {
            mediaSession.setPlayingBook(
                serverId = info.serverId,
                bookUuid = info.bookUuid,
                bookType = info.bookType,
                bookTitle = info.bookTitle,
            )
        }
        updatePlaybackTimeline()
        return servicePlayer
    }

    private fun ensureLocalPlayer(): TtsEnginePlayer {
        val currentPlayer = player
        if (currentPlayer != null && ownsPlayer) return currentPlayer

        releaseCurrentPlayer(stopSharedPlayer = true)
        val localPlayer = playerProvider.createLocalPlayer()
        attachPlayer(localPlayer, ownsPlayer = true)
        return localPlayer
    }

    private fun attachPlayer(nextPlayer: TtsEnginePlayer, ownsPlayer: Boolean) {
        if (player === nextPlayer) return
        releaseCurrentPlayer(stopSharedPlayer = false)
        player = nextPlayer
        nextPlayer.setVolume(volume)
        this.ownsPlayer = ownsPlayer
        nextPlayer.addListener(playerListener)
    }

    private fun releaseCurrentPlayer(stopSharedPlayer: Boolean) {
        val currentPlayer = player ?: return
        currentPlayer.removeListener(playerListener)
        if (ownsPlayer) {
            currentPlayer.stop()
            currentPlayer.clearItems()
            currentPlayer.release()
        } else if (stopSharedPlayer) {
            mediaSession.stop()
        }
        player = null
        ownsPlayer = false
    }

    private fun createPlayerItem(file: Path, index: Int, partStartMs: Long? = null): TtsEnginePlayerItem {
        val info = playbackInfo
        // RA-38: each sentence names its own chapter, so the title moves on where the reader's header does.
        val (title, artist) = info?.mediaLinesAt(index) ?: (DEFAULT_BOOK_TITLE to DEFAULT_APP_NAME)
        return TtsEnginePlayerItem(
            mediaId = "tts:${info?.bookUuid.orEmpty()}:$index",
            file = file,
            title = title,
            artist = artist,
            displayTitle = title,
            artworkData = info?.coverArtwork,
            // A later part starts after the voice's own head quiet: 59 to 67 ms in 8 Kokoro part files (long-sentence-parts-phones), so a cut adds no leading silence of its own.
            clipStartUs = maxOf(readyPrimingUs[index] ?: 0L, if (partStartMs != null && partStartMs > 0L) PART_HEAD_SKIP_US else 0L),
            partStartMs = partStartMs,
        )
    }

    /**
     * The speech server's failure of each sentence this engine itself made (QA-BUG-0574): a preview on the shared synthesizer
     * cannot replace it, and a prefetch of another sentence cannot set or clear it. An entry goes when its sentence plays, or
     * when a later attempt fails without one or throws.
     */
    private val ownEndpointFailures = mutableMapOf<Int, SpeechFailure>()

    /**
     * The one place playback asks for a sentence's file. The fast path is an already ready
     * file; missing that, this waits — for the prefetch job, or for synthesis itself.
     *
     * A miss here while the session has already been audible is exactly "playback waited
     * for synthesis": the gap TTS-F26 describes, and the second trigger of design
     * decision 3. The report is made after the decision to wait and changes nothing about
     * it — not the file returned, not the order, not cancellation, not a player call — so
     * **playback behaves exactly as it did**. The first sentence of a session is a load,
     * not a gap, which is the distinction [hasPlayedInSession] already draws for
     * [_isLoading] a few lines above.
     */

    private suspend fun getOrSynthesize(index: Int, continuous: Boolean): Path? {
        readyFiles[index]
            ?.takeIf { cached -> cached.existsNonEmpty() }
            ?.let { cached -> ownEndpointFailures.remove(index); return cached }
        readyFiles.remove(index)
        // RA-3 review: a wait after a jump (skip, seek, Previous/Next, Play) is the user's,
        // not the phone falling behind; only reading on by itself counts.
        // RA-34: a chapter's first sentence waits on synthesis, not on a slow phone: never counted.
        if (!hasPlayedInSession || !continuous) {
            traceWaitedForSynthesis = true
            TtsTrace.log("synth.wait", "ch" to playbackInfo?.chapterHref, "idx" to index, "first" to true)
            prefetchJobs[index]?.join()
            return synthesizeIfMissing(index, failOnError = true)
        }
        underruns.recordWait()
        val waitStarted = TimeSource.Monotonic.markNow()
        traceWaitedForSynthesis = true
        TtsTrace.log("synth.wait", "ch" to playbackInfo?.chapterHref, "idx" to index, "first" to false)
        prefetchJobs[index]?.join()
        return synthesizeIfMissing(index, failOnError = true)
            .also { underruns.sentenceStarted(waitMs = waitStarted.elapsedNow().inWholeMilliseconds) }
            .also { TtsTrace.log("synth.done", "ch" to playbackInfo?.chapterHref, "idx" to index, "ms" to waitStarted.elapsedNow().inWholeMilliseconds, "ok" to (it != null)) }
    }

    private fun liveKeysFor(
        settings: PreparedVoiceSettings,
        language: String?,
        rules: List<ScopedPronunciationRule>,
    ): Lazy<List<String>?> {
        val identity = LiveSaveKeyIdentity(sentencesFingerprint, settings, language, rules)
        liveKeys?.takeIf { it.first == identity }?.let { return it.second }
        val chapter = sentences
        val keys = lazy {
            chapter.map { sentence ->
                audioGenerator.preparedKeyForPlayback(
                    SpokenTexts.spoken(sentence.text, rules), settings.voiceId, settings.modelVersion,
                    settings.rate, settings.pitch, language,
                ) ?: return@lazy null
            }
        }
        liveKeys = identity to keys
        return keys
    }

    private suspend fun synthesizeIfMissing(index: Int, failOnError: Boolean = false): Path? = try {
        synthesizeSentence(index, failOnError)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        // A throw is no server answer: an earlier refusal of this sentence must not be shown for it.
        ownEndpointFailures.remove(index)
        throw error
    }

    private suspend fun synthesizeSentence(index: Int, failOnError: Boolean): Path? {
        readyFiles[index]
            ?.takeIf { cached -> cached.existsNonEmpty() }
            ?.let { cached -> ownEndpointFailures.remove(index); return cached }
        readyFiles.remove(index)

        val sentence = sentences.getOrNull(index) ?: return null
        val playback = playbackInfo
        val chapterHref = playback?.chapterHref
        castPieces?.getOrNull(index)?.let { pieces ->
            synthesizeCast(index, pieces, playback)?.let { ownEndpointFailures.remove(index); return it }
            // A piece failed or the voices' audio cannot be joined: the sentence reads in the narrator's voice below.
        }
        val preparedOther = preparedChapterSource as? PreparedChapterSource.PreparedOther
        if (preparedOther != null && playback != null && chapterHref != null) {
            val key = preparedOther.chapter.keys.getOrNull(index)
            val preparedResult = if (key == null) null else try {
                    audioGenerator.preparedAudioForPlayback(
                        bookId = playback.bookUuid,
                        serverId = playback.serverId,
                        chapterHref = chapterHref,
                        key = key,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            val preparedFile = preparedResult?.takeIf { result -> result.status == TtsSynthesisStatus.SUCCESS }
                ?.file
                ?.takeIf { file -> file.isNonEmptyFile() }
            if (preparedFile != null) {
                ownEndpointFailures.remove(index)
                preparedAudioIndices += index
                readyFiles[index] = preparedFile
                preparedResult.primingUs?.let { priming -> readyPrimingUs[index] = priming } ?: readyPrimingUs.remove(index)
                readyLiveAudio.remove(index)
                val preparedDurationMs = scaledPreparedDuration(preparedOther.chapter.durationsMs[index], preparedOther.speed)
                // The file's own length: the player's is unknown or stale on an auto transition (RA-2).
                readyDurationsMs[index] = preparedDurationMs
                updateSentenceDuration(index, preparedDurationMs)
                return preparedFile
            }
            preparedAudioIndices.remove(index)
        }
        val pronunciation = SpokenTexts.snapshot(playback?.bookUuid)
        val liveSettings = if (chapterHref == null || preparedOther != null) null else runCatching {
            PreparedVoiceSettings(
                voiceId = voiceId,
                modelVersion = synthesizer.activeModelVersion(voiceId),
                rate = TtsSpeechRate.coerce(rate),
                pitch = pitch,
            ).forBook(playback?.bookLanguage)
        }.getOrNull()
        val liveKeys = liveSettings?.let { settings -> liveKeysFor(settings, playback?.bookLanguage, pronunciation) }
        val synthesisPitch = if (voiceId.neuralVoicePackage() != null) {
            DEFAULT_PLAYBACK_PITCH
        } else {
            pitch
        }
        val workStartedMs = clockMs()
        val madeEarlier = madeAhead(sentence.text)
        val spoken = SpokenTexts.spoken(sentence.text, pronunciation)
        // QA-BUG-3014: a long sentence of a slow (or unknown) live neural voice is made in parts; the first part plays while the rest is made.
        val parts = if (madeEarlier == null && preparedOther == null && !audioGenerator.isCached(spoken, voiceId, rate, synthesisPitch, playback?.bookLanguage, pitch)) partsOf(index, spoken) else listOf(spoken)
        val result = madeEarlier ?: audioGenerator.synthesizeForPlayback(
            text = parts[0],
            voiceId = voiceId,
            rate = rate,
            synthesisPitch = synthesisPitch,
            preparedPitch = pitch,
            language = playback?.bookLanguage,
            offlineOnly = playback?.offlineVoicesOnly == true,
        )
        val file = result.file
        if (result.status == TtsSynthesisStatus.SUCCESS && file != null && systemFileSystem.exists(file)) {
            ownEndpointFailures.remove(index)
            readyFiles[index] = file
            // An exact prepared chapter's files come this way too (RA-25).
            result.primingUs?.let { priming -> readyPrimingUs[index] = priming } ?: readyPrimingUs.remove(index)
            if (parts.size == 1 && preparedOther == null && file.name.substringAfterLast('.', "").equals("wav", ignoreCase = true) &&
                playback != null && chapterHref != null && liveSettings != null && liveKeys != null
            ) {
                readyLiveAudio[index] = TtsPreparedLiveAudioSave(
                    id = PreparedChapterId(playback.bookUuid, playback.serverId, chapterHref),
                    settings = liveSettings,
                    keys = liveKeys,
                    sentenceIndex = index,
                    wav = file,
                )
            } else {
                readyLiveAudio.remove(index)
            }
            if (parts.size > 1) {
                val made = MadeParts(parts).also { it.files += file; it.speechMs += partSpeechMs(result.durationMs, parts[0]) }
                madeParts[index] = made
                TtsTrace.log("pacing.parts", "i" to index, "n" to parts.size, "chars" to parts.joinToString("/") { it.length.toString() }, "why" to if (production.rate == null) "unknown" else "slow")
                if (!result.cached && result.durationMs != null) production.record(parts[0].count { !it.isWhitespace() }, made.speechMs[0], clockMs() - workStartedMs)
                fastVoices.update(voiceId, production)
                setPartsDuration(index, made)
                made.job = scope.launch { makeRemainingParts(index, made) }
                return file
            }
            result.durationMs?.let { durationMs ->
                readyDurationsMs[index] = playbackDurationMs(index, durationMs)
                updateSentenceDuration(index, readyDurationsMs.getValue(index))
                if (madeEarlier == null && !result.cached) {
                    production.record(sentence.text.count { !it.isWhitespace() }, durationMs, clockMs() - workStartedMs)
                    fastVoices.update(voiceId, production)
                    TtsTrace.log("pacing.rate", "idx" to index, "speechMs" to durationMs, "workMs" to clockMs() - workStartedMs, "rate" to production.rate)
                }
            }
            return file
        }

        if (result.status == TtsSynthesisStatus.CANCELLED) {
            throw CancellationException("TTS synthesis cancelled")
        }
        SpeechFailure.entries.firstOrNull { it.name == result.error }
            ?.let { ownEndpointFailures[index] = it }
            ?: ownEndpointFailures.remove(index)
        if (failOnError) {
            throw TtsPlaybackStartException(
                if (voiceNotOnThisDevice()) TtsPlaybackFailureReason.VOICE_UNUSABLE else synthesisFailureReason(voiceId, ownEndpointFailures[index]),
            )
        }
        return null
    }

    /** The parts [spoken] is made in: one unless it is a live neural sentence of a voice not known fast (never prepared, cast, translated or system voice). */
    private fun partsOf(index: Int, spoken: String): List<String> =
        if (translationAudio != null || castPieces?.getOrNull(index) != null || voiceId.neuralVoicePackage() == null) listOf(spoken)
        else ReadAloudPacing.cutsFor(spoken, production.fast || voiceId in fastVoices, production.workSlope, production.settled)

    private fun partsOutstanding(index: Int): Boolean = madeParts[index]?.let { (queuedParts[index] ?: 0) < it.texts.size } == true

    /** The sentence's length: what is made plus an estimate of the parts not made yet, the true sum once every part is made. */
    private fun setPartsDuration(index: Int, made: MadeParts) {
        val rest = made.texts.drop(made.files.size).sumOf { estimatedSpeechMs(it) }
        readyDurationsMs[index] = playbackDurationMs(index, made.speechMs.sum() + rest)
        updateSentenceDuration(index, readyDurationsMs.getValue(index))
    }

    private fun estimatedSpeechMs(text: String): Long {
        val chars = text.count { !it.isWhitespace() }
        return production.estimateSpeechMs(chars) ?: (chars * (production.msPerChar ?: ReadAloudPacing.DEFAULT_MS_PER_CHAR)).toLong()
    }

    /** A made part's speech length; a part whose file gave no duration counts at its estimate, never 0 ms (QA-BUG-3029). */
    private fun partSpeechMs(durationMs: Long?, text: String): Long = durationMs ?: estimatedSpeechMs(text)

    /** Makes part [k] of [made]; false when it got no audio. */
    private suspend fun makePart(index: Int, made: MadeParts, k: Int): Boolean {
        val started = clockMs()
        val playback = playbackInfo
        val result = audioGenerator.synthesizeForPlayback(
            text = made.texts[k], voiceId = voiceId, rate = rate, synthesisPitch = DEFAULT_PLAYBACK_PITCH, preparedPitch = pitch,
            language = playback?.bookLanguage, offlineOnly = playback?.offlineVoicesOnly == true,
        )
        if (result.status == TtsSynthesisStatus.CANCELLED) throw CancellationException("TTS synthesis cancelled")
        val file = result.file?.takeIf { result.status == TtsSynthesisStatus.SUCCESS && systemFileSystem.exists(it) } ?: return false
        // The sentence was let go while this part was made: nothing is kept.
        if (madeParts[index] !== made) return true
        made.files += file
        made.speechMs += partSpeechMs(result.durationMs, made.texts[k])
        if (!result.cached && result.durationMs != null) production.record(made.texts[k].count { !it.isWhitespace() }, result.durationMs, clockMs() - started)
        fastVoices.update(voiceId, production)
        TtsTrace.log("pacing.part", "i" to index, "k" to k)
        setPartsDuration(index, made)
        return true
    }

    private suspend fun makeRemainingParts(index: Int, made: MadeParts) {
        while (madeParts[index] === made && !made.complete) {
            // A part with no audio, cancelled or thrown ends the job; a queue already waiting for it reports it as a sentence with no audio is, otherwise the wait at the end of the queue retries.
            val made1 = try {
                makePart(index, made, made.files.size)
            } catch (cancelled: CancellationException) {
                if (currentCoroutineContext()[Job]?.isActive != true) throw cancelled
                false
            } catch (error: Exception) {
                false
            }
            if (!made1) {
                if (madeParts[index] === made && index == currentIndex && playerReachedEndOfQueue) {
                    launchEngineStart { throw TtsPlaybackStartException(synthesisFailureReason(voiceId, null)) }
                }
                return
            }
            if (madeParts[index] === made) partArrived(index, made)
        }
    }

    /** A part was made: the player is given it, appended to the queue, or (the queue had run out waiting for it) as a fresh playlist. */
    private fun partArrived(index: Int, made: MadeParts) {
        val playbackPlayer = player ?: return
        val queued = queuedParts[index] ?: 0
        if (index == currentIndex && playerReachedEndOfQueue && queued in 1 until made.files.size && !holdingFirstSound) {
            // An ended player ignores an appended item: the parts not played yet go in a new playlist.
            val items = (queued until made.files.size).map { createPlayerItem(made.files[it], index, made.startMs(it)) }
            queuedParts[index] = made.files.size
            playbackPlayer.setItems(items)
            playerReachedEndOfQueue = false
            isStartingSentence = false
            playbackPlayer.prepare()
            if (!isPauseRequested) playbackPlayer.play()
        }
        appendReadyFilesToPlaylist()
    }

    /** Parts made and queued, the player's queue ran out: nothing new to play, and the job is gone: make the missing part here, as a sentence with no audio is. */
    private fun waitForPart(index: Int, made: MadeParts) {
        if ((queuedParts[index] ?: 0) < made.files.size) return partArrived(index, made) // made just before the queue ran out
        if (made.job?.isActive == true) return
        launchEngineStart {
            if (!makePart(index, made, made.files.size)) throw TtsPlaybackStartException(synthesisFailureReason(voiceId, null))
            partArrived(index, made)
            made.job = scope.launch { makeRemainingParts(index, made) }
        }
    }

    /** Parts of every sentence but [exceptIndex] that are not all made are let go (their job stops and the sentence is made again when it is reached); [all]: complete ones too. */
    private fun dropParts(exceptIndex: Int? = null, all: Boolean = false, keep: Int? = null) {
        for ((i, made) in madeParts.toList()) {
            if (i == exceptIndex || i == keep || (!all && made.complete)) continue
            made.job?.cancel()
            madeParts.remove(i)
            queuedParts.remove(i)
            if (!all) { readyFiles.remove(i); readyDurationsMs.remove(i) }
        }
    }

    private val joinedPins = ArrayList<Path>()

    private fun releaseJoinedPins() {
        val held = joinedPins.toList()
        joinedPins.clear()
        held.forEach { runCatching { audioGenerator.unpinFile(it) } }
    }

    /** One cast sentence: each piece in its voice (cached like any sentence), joined into one file. Null when that cannot be done. */
    private suspend fun synthesizeCast(index: Int, pieces: List<com.retro99.reader.domain.cast.SpokenPiece>, playback: TtsPlaybackInfo?): Path? {
        val files = ArrayList<Path>()
        runCatching { Logger.i(tag = TAG) { "Cast sentence $index: " + pieces.joinToString(" | ") { "${it.voiceId}: ${it.text.take(24)}" } } }
        for (piece in pieces) {
            val result = audioGenerator.synthesizeForPlayback(
                text = piece.text, voiceId = piece.voiceId, rate = rate,
                synthesisPitch = if (piece.voiceId.neuralVoicePackage() != null) DEFAULT_PLAYBACK_PITCH else pitch,
                preparedPitch = pitch, language = playback?.bookLanguage,
                offlineOnly = playback?.offlineVoicesOnly == true,
            )
            if (result.status == TtsSynthesisStatus.CANCELLED) throw CancellationException("TTS synthesis cancelled")
            files += result.file?.takeIf { result.status == TtsSynthesisStatus.SUCCESS && systemFileSystem.exists(it) } ?: return null
        }
        val first = files.first()
        if (files.size == 1) {
            readyFiles[index] = first
            readyLiveAudio.remove(index)
            return first
        }
        val target = first.parent?.div(castJoinedFileName(pieces, rate, pitch)) ?: return null
        val durationMs = try {
            WavJoiner.joinFiles(files, pieces.map { it.voiceId }, target, CAST_VOICE_GAP_MS)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null
        val joined = target
        // Same cache folder as every sentence: counted toward the cap, and held while queued or playing.
        audioGenerator.fileStored(joined)
        audioGenerator.pinFile(joined)
        joinedPins += joined
        readyDurationsMs[index] = playbackDurationMs(index, durationMs)
        updateSentenceDuration(index, readyDurationsMs.getValue(index))
        readyFiles[index] = joined
        readyPrimingUs.remove(index)
        readyLiveAudio.remove(index)
        return joined
    }

    /** Plan 3.6: prepared audio played this far, and the voice to read on with is not here. */
    private fun voiceNotOnThisDevice(): Boolean =
        runCatching { synthesizer.availableVoices().firstOrNull { voice -> voice.id == voiceId }?.needsDownload == true }
            .getOrDefault(false)

    /** The pieces from [from] to make in advance: the count of old (4, 6 after stalls), widened by the time the text ahead will take (QA-BUG-3003). */
    private fun lookaheadAt(from: Int): List<PacingPiece> {
        val base = if (underruns.shouldExtendLookahead) PREFETCH_AHEAD_AFTER_STALLS else PREFETCH_AHEAD
        val view = ReadAloudPacing.view(
            from, sentences.size, ReadAloudPacing.MAX_LOOKAHEAD, (production.msPerChar ?: (ReadAloudPacing.DEFAULT_MS_PER_CHAR / rate.coerceAtLeast(0.1f))) / playerSpeed(),
            chars = { sentences[it].text.count { c -> !c.isWhitespace() } }, speechMs = { readyDurationsMs[it] },
            ready = { readyFiles[it]?.existsNonEmpty() == true },
            estimateMs = { chars -> production.estimateSpeechMs(chars)?.let { (it / playerSpeed()).toLong() } },
        )
        val count = ReadAloudPacing.lookaheadCount(view, production.rate, base, ReadAloudPacing.MAX_LOOKAHEAD, playerSpeed())
        if (count > base) TtsTrace.log("pacing.lookahead", "from" to from, "base" to base, "count" to count, "rate" to production.rate)
        return view.take(count)
    }

    private fun prefetch(from: Int) {
        if (sentences.isEmpty()) return
        if (prefetchHolds > 0) return
        translationAudio?.prefetch(sentences, from - 1, rate, pitch)
        // Listen translated: the originals are not spoken, so their audio is made only for a sentence whose translation fails.
        if (translationOnly && translationAudio != null) {
            prefetchListenFallbacks(from)
            return
        }
        val end = (from + lookaheadAt(from).size).coerceAtMost(sentences.size)
        var preceding: Job? = null
        for (index in from until end) {
            if (index < 0) continue
            if (readyFiles[index]?.existsNonEmpty() == true) continue
            val scheduled = prefetchJobs[index]
            if (scheduled != null) {
                preceding = scheduled
                continue
            }
            readyFiles.remove(index)
            val previousJob = preceding
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val runningJob = currentCoroutineContext()[Job]
                val prefetchGeneration = generation
                try {
                    // Enter synthesis in playback order even when cache lookups switch dispatchers.
                    previousJob?.join()
                    // The parts of every earlier sentence come first: a long sentence's speech stops between parts when another is made in between.
                    madeParts.filterKeys { it < index }.values.forEach { it.job?.join() }
                    synthesizeIfMissing(index)
                    madeParts[index]?.job?.join()
                    if (prefetchGeneration == generation) {
                        appendReadyFilesToPlaylist()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Prefetch is opportunistic; the foreground playback request retries
                    // synthesis and owns the user-visible outcome/diagnostic boundary.
                } finally {
                    if (prefetchJobs[index] === runningJob) {
                        prefetchJobs.remove(index)
                    }
                }
            }
            prefetchJobs[index] = job
            preceding = job
            job.start()
        }
        if (end == sentences.size) readNextChapterAhead()
    }

    /**
     * Listen translated: for the next sentences, wait (bounded) for the translation clip and make the original only
     * when none comes, so a sentence read as it is starts at once. The sentence is then marked for no wait.
     */
    private fun prefetchListenFallbacks(from: Int) {
        val translations = translationAudio ?: return
        for (index in from until (from + LISTEN_FALLBACK_AHEAD).coerceAtMost(sentences.size)) {
            val sentence = sentences.getOrNull(index) ?: continue
            if (index < 0 || prefetchJobs.containsKey(index) || readyFiles[index]?.existsNonEmpty() == true) continue
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val runningJob = currentCoroutineContext()[Job]
                try {
                    val clip = withTimeoutOrNull(LISTEN_CLIP_WAIT_MS) { translations.clipFor(sentence, rate, pitch) }
                    if (clip == null && translationAudio === translations) {
                        listenFallback += index
                        synthesizeIfMissing(index)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Opportunistic: the foreground start retries and owns the outcome.
                } finally {
                    if (prefetchJobs[index] === runningJob) prefetchJobs.remove(index)
                }
            }
            prefetchJobs[index] = job
            job.start()
        }
    }

    /** RA-34: once this chapter's last sentences are on their way, the next chapter's first ones. */
    private fun readNextChapterAhead() {
        val info = playbackInfo ?: return
        val href = info.chapterHref ?: return
        val opening = nextChapterOpening ?: return
        if (!completeChapterOnEnd || info.isLastChapter || nextChapterAheadFrom == href) return
        // A short chapter reaches its end while its own opening, made ahead, is still being taken.
        // shortcut: waits for the next prefetch to try again, a chapter shorter than that gets none.
        if (nextChapterAheadFrom == null && (nextChapterAhead?.isActive == true || nextChapterAheadAudio.isNotEmpty())) return
        // A short chapter's own opening may still be on its way: this chapter's end goes first.
        dropNextChapterAhead()
        nextChapterAheadFrom = href
        val voice = voiceId
        val speechRate = rate
        val speechPitch = pitch
        nextChapterAhead = scope.launch {
            awaitSynthesisQuiet()
            // A start cancels the jobs of the sentences ahead until its own prefetch remakes them: quiet then is not done. Try again at
            // the next prefetch. shortcut: a sentence that cannot be made keeps the opening for the hand-over.
            if ((currentIndex until sentences.size).any { readyFiles[it]?.existsNonEmpty() != true }) {
                TtsTrace.log("pacing.ahead.wait", "playing" to currentIndex)
                nextChapterAheadFrom = null
                return@launch
            }
            val texts = runCatching { opening(info.bookUuid, href) }.getOrNull().orEmpty().take(NEXT_CHAPTER_AHEAD)
            currentCoroutineContext().ensureActive()
            nextChapterAheadTexts = texts
            TtsTrace.log("pacing.ahead", "ch" to href, "texts" to texts.size, "playing" to currentIndex)
            val pending = texts.associateWith { CompletableDeferred<TtsSynthesisResult?>() }
            nextChapterAheadAudio.putAll(pending)
            try {
                for ((text, ready) in pending) {
                    val audio = runCatching {
                        audioGenerator.synthesizeForPlayback(
                            text = SpokenTexts.spoken(info.bookUuid, text),
                            voiceId = voice,
                            rate = speechRate,
                            synthesisPitch = if (voice.neuralVoicePackage() != null) DEFAULT_PLAYBACK_PITCH else speechPitch,
                            preparedPitch = speechPitch,
                            language = info.bookLanguage,
                            offlineOnly = info.offlineVoicesOnly,
                        )
                    }.onFailure { error -> if (error is CancellationException) throw error }
                        .getOrNull()
                        ?.takeIf { result -> result.status == TtsSynthesisStatus.SUCCESS && result.file != null }
                    if (audio == null && nextChapterAheadAudio[text] === ready) nextChapterAheadAudio.remove(text)
                    ready.complete(audio)
                }
            } finally {
                pending.values.forEach { it.complete(null) }
            }
        }
    }

    /** Lifts [awaitSynthesisQuiet] when the last word hold lifts. */
    private var holdLifted: CompletableDeferred<Unit>? = null

    /**
     * Returns when no prefetch and no part job runs and no word hold is on: the next chapter's opening never takes the synthesis
     * permit from the parts of the sentence being played or the sentences ahead (a snapshot of the jobs is not enough: a start or a
     * word hold cancels the prefetch jobs it was taken from, and a cancelled job lets a join go at once).
     */
    private suspend fun awaitSynthesisQuiet() {
        while (true) {
            val busy = prefetchJobs.values.filter { it.isActive } + madeParts.values.mapNotNull { it.job }.filter { it.isActive }
            if (busy.isNotEmpty()) { busy.joinAll(); continue }
            if (prefetchHolds == 0) return
            CompletableDeferred<Unit>().also { holdLifted = it }.await()
        }
    }

    private fun dropNextChapterAhead() {
        val running = nextChapterAhead
        nextChapterAhead = null
        nextChapterAheadFrom = null
        nextChapterAheadTexts = null
        nextChapterAheadAudio.clear()
        running?.cancel()
    }

    /**
     * RA-34: a move to [index] keeps the work ahead only when it starts the chapter that work is
     * the opening of; a move within the chapter it was made from, or past the opening, drops it.
     */
    private fun dropNextChapterAheadOnMove(index: Int) {
        if (nextChapterAhead == null) return
        val startsOpening = nextChapterAheadFrom == null && index < nextChapterAheadTexts.orEmpty().size
        if (!startsOpening) dropNextChapterAhead()
    }

    /** What the work ahead made, or is making, for [text] in the chapter it is the opening of. */
    private suspend fun madeAhead(text: String): TtsSynthesisResult? {
        if (nextChapterAheadFrom != null) return null
        val ready = nextChapterAheadAudio[text] ?: return null
        val audio = ready.await()
        if (nextChapterAheadAudio[text] !== ready) return null
        nextChapterAheadAudio.remove(text)
        return audio?.takeIf { result -> result.file?.let(systemFileSystem::exists) == true }
    }

    private var prefetchHolds = 0

    /**
     * Holds sentence prefetch and drops queued prefetch work past the next sentence, so a
     * one-word synthesis reaches the single synthesis permit ahead of read-aloud's backlog.
     * The sentence that plays next is never cancelled. Pair with [resumePrefetchAfterWord].
     */
    fun holdPrefetchForWord() {
        prefetchHolds++
        cancelPrefetch(exceptIndex = currentIndex + 1, keepPartsOf = currentIndex)
    }

    /** Lifts one hold and refills the backlog when the last hold lifts. */
    fun resumePrefetchAfterWord() {
        if (prefetchHolds == 0) return
        prefetchHolds--
        holdLifted?.complete(Unit)
        if (prefetchHolds > 0) return
        if (sentences.isNotEmpty() && currentIndex >= 0) {
            prefetch(currentIndex + 1)
        }
    }

    private fun cancelPrefetch(exceptIndex: Int? = null, keepPartsOf: Int? = null) {
        dropParts(exceptIndex, keep = keepPartsOf)
        // A job that never started finishes inside cancel(), and its completion handler removes itself from the map (a
        // ConcurrentModificationException when this walked the map itself, QA-BUG-0946): walk a copy.
        for ((index, job) in prefetchJobs.toList()) {
            if (index != exceptIndex) {
                prefetchJobs.remove(index)
                job.cancel()
            }
        }
    }

    private fun cancelActiveSynthesis() {
        activeSynthesisJob?.cancel()
        activeSynthesisJob = null
    }

    /**
     * The player ran out of audio. The engine moves on itself rather than leaving it to
     * the player: a clip appended in the window just before the end-of-queue callback
     * (5 ms, on the phone of 2026-10-09) is behind a player that has already finished and
     * will never be played, which left narration silent mid-chapter with no event at all
     * (TTS-F26). Starting the next sentence again costs nothing — its clip is already in
     * [readyFiles], and [buildPlaylist] re-queues it and everything ready after it.
     */
    private fun onSentenceCompleted() {
        // Player callbacks already posted before a stop or pause may still arrive.
        // The session, not just its index, owns permission to advance (TTS-F25).
        if (!isSessionRunning.value) return
        // The player played its last queued part and the next one is not made yet: that is no end of the sentence, it waits for the part.
        madeParts[currentIndex]?.takeIf { partsOutstanding(currentIndex) }?.let { waitForPart(currentIndex, it); return }
        // The translation clip ended: the sentence was already reported heard when its own audio ended.
        val translationEnded = inTranslation
        // Listen translated: the clip is the sentence, so its end is the sentence heard.
        val clipWasSentence = listenClipVoiceId != null
        inTranslation = false
        listenClipVoiceId = null
        if (!translationEnded || clipWasSentence) heard.onEnded()?.let(::emitFinished)
        // A seek or skip target is being prepared; it starts on its own.
        if (pendingStartToken != null) return

        val translations = translationAudio
        val sentence = sentences.getOrNull(currentIndex)
        if (!translationEnded && !translationOnly && translations != null && sentence != null) {
            launchEngineStart { playTranslation(sentence, translations) }
            return
        }
        launchEngineStart { readOn() }
    }

    private suspend fun readOn() {
        val next = currentIndex + 1
        if (next <= sentences.lastIndex) {
            startSentence(next, continuous = true)
        } else {
            if (completeChapterOnEnd) completeChapter() else stopInternal()
        }
    }

    /**
     * Bilingual reading: the sentence's own audio played out, so its translation plays now on the same player;
     * the highlight and the position stay on the original. Without a clip (no voice, no model) it reads on at once.
     */
    private suspend fun playTranslation(sentence: TtsSentence, translations: TranslationAudio) {
        val token = ++generation
        val job = currentCoroutineContext()[Job]
        activeSynthesisJob = job
        translationPending = true
        val clip = try {
            translations.clipFor(sentence, rate, pitch)
        } finally {
            translationPending = false
            if (activeSynthesisJob === job) activeSynthesisJob = null
        }
        if (token != generation) return
        val playbackPlayer = player
        if (clip == null || playbackPlayer == null || !clip.file.existsNonEmpty()) {
            readOn()
            return
        }
        playClip(playbackPlayer, sentence, clip)
    }

    /** Puts the translation [clip] of [sentence] on [playbackPlayer] and plays it (waits silent when paused). */
    private fun playClip(playbackPlayer: TtsEnginePlayer, sentence: TtsSentence, clip: TranslationClip, isSentence: Boolean = false) {
        val info = playbackInfo
        val (title, artist) = info?.mediaLinesAt(sentence.index) ?: (DEFAULT_BOOK_TITLE to DEFAULT_APP_NAME)
        playbackPlayer.setPlaybackParameters(speed = TtsSpeechRate.playerSpeed(clip.voiceId, rate), pitch = DEFAULT_PLAYBACK_PITCH)
        inTranslation = true
        listenClipVoiceId = if (isSentence) clip.voiceId else null
        playbackPlayer.setItems(
            listOf(
                TtsEnginePlayerItem(
                    mediaId = "$TTS_MEDIA_ID_PREFIX${info?.bookUuid.orEmpty()}:t${sentence.index}",
                    file = clip.file, title = title, artist = artist, displayTitle = title, artworkData = info?.coverArtwork,
                ),
            ),
        )
        playerReachedEndOfQueue = false
        playbackPlayer.prepare()
        if (isPauseRequested) {
            isStartingSentence = false
            updateSessionRunning()
        } else {
            playbackPlayer.play()
        }
    }

    /**
     * Listen translated: the sentence's translation is its audio. The highlight is on the sentence already; while the
     * clip is made the engine shows its busy state (never a silent stall) and plays nothing. True when the clip plays
     * (or this start was replaced meanwhile); false when there is no clip (no voice, no model), so the sentence is read as it is.
     */
    private suspend fun playTranslationOnly(sentence: TtsSentence, token: Int, sentenceProgress: Double): Boolean {
        val translations = translationAudio ?: return false
        prefetch(sentence.index + 1)
        // Decided already: its translation did not come, and its original was made meanwhile.
        if (sentence.index in listenFallback) return false
        translationPending = true
        _isLoading.value = true
        val waitStarted = TimeSource.Monotonic.markNow()
        // A hanging translator or voice must not hold the sentence for ever: after the wait it is read as it is.
        val clip = try {
            withTimeoutOrNull(LISTEN_CLIP_WAIT_MS) { translations.clipFor(sentence, rate, pitch) }
        } finally {
            translationPending = false
            if (token == generation) _isLoading.value = !hasPlayedInSession
        }
        if (clip == null) listenFallback += sentence.index
        TtsTrace.log("listen.clip", "idx" to sentence.index, "waitedMs" to waitStarted.elapsedNow().inWholeMilliseconds, "clip" to (clip != null))
        if (token != generation) return true
        if (clip == null || !clip.file.existsNonEmpty()) return false
        val playbackPlayer = ensurePlayer()
        if (playbackPlayer == null) {
            stopInternal()
            throw TtsPlaybackStartException(TtsPlaybackFailureReason.PLAYER_UNAVAILABLE)
        }
        if (token != generation) return true
        pendingSentenceProgress = sentenceProgress.coerceIn(0.0, 1.0)
        queuedSentenceIndices.clear()
        queuedSentenceIndices.add(sentence.index)
        if (pendingStartToken == token) pendingStartToken = null
        heard.onPlaylistStarted(sentence.index, sentenceProgress)
        playClip(playbackPlayer, sentence, clip, isSentence = true)
        return true
    }

    /**
     * The chapter was read to its end, by the voice or by Next on its last sentence (round 7, 6b).
     * The next chapter is about to start, so the service has to live through the handover: a
     * service stopped here and started again a second later is being started from the
     * background, which the system refuses to promote to the foreground, and then stops for
     * being idle (TTS-F30).
     */
    private fun completeChapter() {
        TtsTrace.log("chapter.end", "ch" to playbackInfo?.chapterHref, "idx" to currentIndex)
        stopInternal(keepSharedPlayer = true)
        endedChapter = true
        bookEnded = playbackInfo?.isLastChapter == true ||
            (bookEndedIn != null && bookEndedIn == playbackInfo?.bookUuid to playbackInfo?.chapterHref)
        // No next chapter is due after the book's last: no gap, with or without a hand-over to close it (round 7, finding 2).
        chapterGapOpen = !bookEnded
        if (bookEnded) underruns.reset()
        else underruns.startNextChapter()
        if (!bookEnded) {
            handOverGeneration++
            handOver.value = HandOver.RUNNING
        }
        // QA-BUG-1166: read before either emit, because a collector may run inside tryEmit and stop the engine, which moves the number on.
        val href = playbackInfo?.chapterHref
        val token = handOverGeneration
        openedHandOverToken = token
        _chapterCompleted.tryEmit(href)
        _chapterEnds.tryEmit(ChapterEnd(href, token))
    }

    private fun seekToChapterPosition(positionMs: Long) {
        // A seek after the end does not read, and Previous no longer reads again (RA-7).
        endedChapter = false
        skipOnStart = false
        if (sentences.isEmpty() || currentIndex < 0) return

        val target = chapterTimeline.locate(positionMs)
        dropNextChapterAheadOnMove(target.sentenceIndex)
        val currentPlayer = player
        val currentDurationMs = currentPlayer?.durationMs ?: 0L
        if (
            target.sentenceIndex == currentIndex &&
            // A sentence made in parts starts again from its first part (the player holds one part, not the sentence).
            !madeParts.containsKey(currentIndex) &&
            currentPlayer != null &&
            currentDurationMs > 0L
        ) {
            currentPlayer.seekTo((currentDurationMs * target.sentenceProgress).toLong())
            return
        }

        launchEngineStart {
            startSentence(
                index = target.sentenceIndex,
                sentenceProgress = target.sentenceProgress,
            )
        }
    }

    /**
     * Ends the session. [keepSharedPlayer] leaves the media service's player attached and
     * holding the audio it has, which keeps the media session's timeline non-empty and so
     * keeps both the notification and the foreground service alive; only the chapter
     * handover asks for that, because the next chapter starts within a second.
     */
    private fun stopInternal(
        keepSharedPlayer: Boolean = false,
        keepPreparationOfferAnswer: Boolean = false,
    ) {
        // The session ended for real: nobody owns what plays next. A stop that keeps the shared player is the locator move of a chapter
        // hand-over, which goes on with the same voice and so with its owner (round 8, item 2).
        if (!keepSharedPlayer) {
            playbackOwner = null
            underruns.reset(keepOfferAnswer = keepPreparationOfferAnswer)
        }
        generation++
        handOverGeneration++ // a start holding the token of a hand-over this ends is refused (round 11, item 3)
        handOver.value = HandOver.NONE
        endHold(played = false)
        chapterEndPause = null
        endedChapter = false
        skipOnStart = false
        pendingStartToken = null
        heard.reset()
        currentIndex = -1
        _isPlaying.value = false
        _isLoading.value = false
        _currentSentence.value = null
        _currentSentenceDurationMs.value = 0L
        _playingPreparedVoiceId.value = null
        _preparedReadLive.value = null
        pendingSentenceProgress = null
        queuedSentenceIndices.clear()
        cancelPrefetch()
        cancelActiveSynthesis()
        clearSessionState()
        val currentPlayer = player
        if (currentPlayer != null && ownsPlayer) {
            currentPlayer.stop()
            currentPlayer.clearItems()
        } else if (currentPlayer != null && !keepSharedPlayer) {
            releaseCurrentPlayer(stopSharedPlayer = true)
        }
    }

    /**
     * The player stopped existing under the engine: its service was destroyed, or it was
     * released from outside (TTS-F32). There is nothing left to pause, resume or stop, so
     * the session ends — `isSessionRunning` and `isPlaying` go false and the button shows
     * Play — but the sentence it was on is kept, so one press starts that same sentence
     * again through [resume]'s no-player path and a new player is acquired for it.
     *
     * Nothing is called on the gone player beyond dropping its listener, which is a local
     * list removal: anything else would be a message to a dead thread.
     */
    private fun abandonPlayer() {
        val gonePlayer = player ?: return
        endHold(played = false)
        chapterEndPause = null
        generation++
        pendingStartToken = null
        heard.reset()
        _isPlaying.value = false
        _isLoading.value = false
        _playingPreparedVoiceId.value = null
        pendingSentenceProgress = null
        queuedSentenceIndices.clear()
        cancelPrefetch()
        cancelActiveSynthesis()
        underruns.reset()
        gonePlayer.removeListener(playerListener)
        player = null
        ownsPlayer = false
        clearSessionState()
    }

    /** The service is replacing its own car queue. Detach the engine without stopping that service. */
    internal fun releaseCarPlayback(info: TtsPlaybackInfo) {
        if (playbackInfo !== info) return
        dropNextChapterAhead()
        endHold(played = false)
        chapterEndPause = null
        endChapterGap()
        detachForExternalPlayback()
        playbackOwner = null
        playbackInfo = null
    }

    private fun detachForExternalPlayback() {
        generation++
        skipOnStart = false
        pendingStartToken = null
        heard.reset()
        currentIndex = -1
        _isPlaying.value = false
        _isLoading.value = false
        _currentSentence.value = null
        _currentSentenceDurationMs.value = 0L
        _playingPreparedVoiceId.value = null
        pendingSentenceProgress = null
        queuedSentenceIndices.clear()
        cancelPrefetch()
        cancelActiveSynthesis()
        clearSessionState()
        underruns.reset()
        releaseCurrentPlayer(stopSharedPlayer = false)
    }

    override fun close() {
        stopInternal()
        releaseJoinedPins()
        // The state collector dies with the scope; tell the session directly so no running state outlives the engine.
        mediaSession.updateSessionState(running = false, audible = false, holdsSentence = false)
        historyWriter?.close()
        scope.cancel()
        releaseCurrentPlayer(stopSharedPlayer = true)
    }

    private fun onSentenceStarted(index: Int) {
        underruns.sentenceStarted()
        // RA-2: never the new sentence with the last one's length; the highlight waits for its own.
        if (index != currentIndex || _currentSentence.value?.index != index) _currentSentenceDurationMs.value = 0L
        currentIndex = index
        _currentSentence.value = sentences.getOrNull(index)
        _isLoading.value = false
        val preparedOther = preparedChapterSource as? PreparedChapterSource.PreparedOther
        _playingPreparedVoiceId.value = if (
            preparedOther?.anotherVoice == true && index in preparedAudioIndices
        ) {
            preparedOther.chapter.voiceId ?: SYSTEM_PREPARED_VOICE_ID
        } else {
            null
        }
        // On an auto transition the player's duration is still unknown, or the last item's (A1).
        val durationMs = readyDurationsMs[index] ?: playbackDurationMs(index, player?.durationMs?.coerceAtLeast(0L) ?: 0L)
        if (durationMs > 0L) {
            updateSentenceDuration(index, durationMs)
        }
        updatePlaybackTimeline()
        prefetch(index + 1)
    }

    /** No session: nothing paused, nothing starting, no player state to carry over. */
    private fun clearSessionState() {
        inTranslation = false
        listenClipVoiceId = null
        translationPending = false
        traceGapStartedAt = -1L
        traceWaitedForSynthesis = false
        tracedAudioIndex = -1
        isPauseRequested = false
        isStartingSentence = false
        playerReachedEndOfQueue = false
        hasPlayedInSession = false
        // "Twice in one session": the next session starts its count again. The
        // falling-behind window is not cleared here: it must outlive a chapter hand-over.
        underruns.resetCount()
        playerPlayWhenReady = false
        updateSessionRunning()
    }

    private fun updateSessionRunning() {
        _isSessionRunning.value =
            !isPauseRequested && (_isPlaying.value || isStartingSentence || playerPlayWhenReady)
        val state = "playing=${_isPlaying.value} loading=${_isLoading.value} session=${_isSessionRunning.value} " +
            "starting=$isStartingSentence paused=$isPauseRequested idx=$currentIndex"
        if (state != tracedState) {
            tracedState = state
            TtsTrace.log("engine.state", "s" to state.replace(' ', ','))
        }
    }

    private var tracedAudioIndex = -1
    private var traceGapStartedAt = -1L
    private var traceWaitedForSynthesis = false
    private var tracedState = ""

    /** Trace only: audio is audible for [currentIndex]; ends a gap that was open. */
    private fun traceAudible() {
        if (!TtsTrace.enabled) return
        val ch = playbackInfo?.chapterHref
        if (traceGapStartedAt >= 0L) {
            TtsTrace.log(
                "audio.gap", "ch" to ch, "idx" to currentIndex, "ms" to TtsTrace.clock() - traceGapStartedAt,
                "why" to if (traceWaitedForSynthesis) "synth" else "player",
            )
        }
        traceGapStartedAt = -1L
        traceWaitedForSynthesis = false
        if (currentIndex < 0 || currentIndex == tracedAudioIndex) return
        tracedAudioIndex = currentIndex
        val voice = voiceId.traceEngineName().lowercase()
        // Prepared clips are .m4a; live ones .wav (RA-15: an Exact chapter can hold both).
        val prepared = readyFiles[currentIndex]?.name?.endsWith(".wav", ignoreCase = true) == false
        TtsTrace.log(
            "audio.start", "ch" to ch, "idx" to currentIndex, "of" to sentences.size, "voice" to voice,
            "mode" to if (prepared) "prepared" else "live", "el" to sentences.getOrNull(currentIndex)?.elementId,
            "durMs" to readyDurationsMs[currentIndex], "speed" to playbackParametersFor(currentIndex).first,
        )
    }

    // A paused playlist may still become ready; a stopped one has no owner at all.
    private val acceptsPlayerCallbacks: Boolean
        get() = isSessionRunning.value || isPauseRequested

    private fun emitFinished(index: Int) {
        val sentence = sentences.getOrNull(index) ?: return
        val audio = readyLiveAudio.remove(index)
        val listener = onLiveAudioFinished
        // Capture the save's write token before notifying observers or recording listening history.
        if (audio != null) listener?.invoke(audio)
        if (TtsTrace.enabled) {
            TtsTrace.log("save.heard", "idx" to index, "wav" to (audio != null),
                "listeners" to if (listener == null) 0 else 1)
        }
        _finishedSentences.tryEmit(sentence)
        recordDeviceVoiceSentence(sentence)
    }

    private fun recordDeviceVoiceSentence(sentence: TtsSentence) {
        val writer = historyWriter ?: return
        val info = playbackInfo ?: return
        val href = info.chapterHref ?: return
        if (info.bookType != BookType.EBOOK || sentencesFingerprint.isBlank()) return
        // QA-BUG-0672: the own voice is a neural voice too, whatever package it is not part of.
        val neural = voiceId.neuralVoicePackage() != null || voiceId.isOwnVoice()
        writer.enqueue(
            TtsDeviceVoiceSentenceCompletion(
                bookId = info.bookUuid,
                serverId = info.serverId,
                chapterHref = href,
                completedAtMs = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                sentenceIndex = sentence.index,
                voiceKind = if (neural) "neural" else "system",
                voiceId = voiceId,
                modelVersion = synthesizer.activeModelVersion(voiceId),
                rateHundredths = (rate * 100).toInt(),
                pitchHundredths = (pitch * 100).toInt(),
                sentenceCount = sentences.size,
                contentFingerprint = sentencesFingerprint,
                systemVoiceEngine = systemVoiceIdentity?.engine,
                systemVoiceName = systemVoiceIdentity?.voiceName,
                systemVoiceLocale = systemVoiceIdentity?.locale,
            ),
        )
    }

    private fun sentenceFingerprint(sentences: List<TtsSentence>): String {
        return sentences.joinToString("\u0000") { it.text }.encodeUtf8().sha256().hex()
    }

    private fun updateSentenceDuration(index: Int, durationMs: Long) {
        if (durationMs <= 0L) return
        chapterTimeline = chapterTimeline.withSentenceDuration(index, durationMs)
        if (index == currentIndex) {
            _currentSentenceDurationMs.value = durationMs
        }
        updatePlaybackTimeline()
    }

    private fun playbackDurationMs(index: Int, playerDurationMs: Long): Long {
        val prepared = preparedChapterSource as? PreparedChapterSource.PreparedOther
        if (prepared == null || index !in preparedAudioIndices) {
            val speed = TtsSpeechRate.playerSpeed(voiceId, rate)
            return if (speed == 1f || playerDurationMs <= 0L) playerDurationMs else scaledPreparedDuration(playerDurationMs, speed)
        }
        return scaledPreparedDuration(prepared.chapter.durationsMs[index], prepared.speed)
    }

    private fun updatePlaybackTimeline() {
        if (showPlaybackNotification && currentIndex >= 0) {
            mediaSession.updateTimeline(
                chapterTimeline = chapterTimeline,
                sentenceIndex = currentIndex,
            )
        }
    }

    /**
     * The player's speed and pitch for sentence [index]: a prepared clip's own scaling, or the
     * voice's pitch for a live one, at 1x unless synthesis was capped below the rate (RA-56).
     */
    private fun playbackParametersFor(index: Int): Pair<Float, Float> {
        val preparedOther = preparedChapterSource as? PreparedChapterSource.PreparedOther
        return if (preparedOther != null && index in preparedAudioIndices) {
            preparedOther.speed to preparedOther.pitch
        } else {
            TtsSpeechRate.playerSpeed(voiceId, rate) to currentPlaybackPitch()
        }
    }

    private fun buildPlaylist(startIndex: Int): List<TtsEnginePlayerItem> {
        val playlist = mutableListOf<TtsEnginePlayerItem>()
        val parameters = playbackParametersFor(startIndex)
        var index = startIndex
        while (index <= sentences.lastIndex) {
            val file = readyFiles[index]
                ?.takeIf { candidate -> candidate.existsNonEmpty() }
                ?: break
            // The player has one speed and pitch: a sentence needing others starts its own playlist.
            if (playbackParametersFor(index) != parameters) break
            val made = madeParts[index]
            if (made == null) playlist += createPlayerItem(file, index)
            else {
                made.files.forEachIndexed { k, part -> playlist += createPlayerItem(part, index, made.startMs(k)) }
                queuedParts[index] = made.files.size
            }
            queuedSentenceIndices += index
            // Bilingual reading: one sentence at a time, its translation goes in between.
            if (translationAudio != null) break
            // The parts not made yet follow when they are made.
            if (made != null && !made.complete) break
            index++
        }
        return playlist
    }

    private fun appendReadyFilesToPlaylist() {
        val playbackPlayer = player ?: return
        if (holdingFirstSound || translationAudio != null || currentIndex < 0 || playbackPlayer.itemCount == 0) return

        var index = queuedSentenceIndices.maxOrNull() ?: (currentIndex + 1)
        val parameters = playbackParametersFor(queuedSentenceIndices.firstOrNull() ?: currentIndex)
        while (index <= sentences.lastIndex) {
            val made = madeParts[index]
            if (index !in queuedSentenceIndices || made != null) {
                val file = readyFiles[index]
                    ?.takeIf { candidate -> candidate.existsNonEmpty() }
                    ?: break
                if (playbackParametersFor(index) != parameters) break
                if (made == null) playbackPlayer.addItem(createPlayerItem(file, index))
                else {
                    // The parts made since this sentence was queued (an ended player is handled by [partArrived]).
                    for (k in (queuedParts[index] ?: 0) until made.files.size) playbackPlayer.addItem(createPlayerItem(made.files[k], index, made.startMs(k)))
                    queuedParts[index] = made.files.size
                    if (!made.complete) { queuedSentenceIndices += index; break }
                }
                queuedSentenceIndices += index
            }
            index++
        }
    }

    private fun sentenceIndexForMediaId(mediaId: String): Int? {
        if (!mediaId.startsWith(TTS_MEDIA_ID_PREFIX)) return null
        return mediaId.substringAfterLast(':').toIntOrNull()
    }

    private companion object {
        const val TAG = "TtsReadAloudEngine"
        const val PART_HEAD_SKIP_US = 55_000L
        const val DEFAULT_BOOK_TITLE = "Reading Aloud"
        const val DEFAULT_APP_NAME = "Parrot"
        const val TTS_MEDIA_ID_PREFIX = "tts:"
        const val PREFETCH_AHEAD = 4
        const val PREFETCH_AHEAD_AFTER_STALLS = 6
        const val HOLD_SLICE_MS = 50L

        /** Listen translated: how long a sentence waits for its translation clip before it is read as it is. */
        const val LISTEN_CLIP_WAIT_MS = 10_000L
        /** Listen translated: sentences ahead whose fallback original is decided early (inside the translations' own window). */
        const val LISTEN_FALLBACK_AHEAD = 2
        const val NEXT_CHAPTER_AHEAD = 2
        const val DEFAULT_PLAYBACK_PITCH = 1f
        /** Silence where a sentence changes voice: long enough to hear that someone else speaks. */
        const val CAST_VOICE_GAP_MS = 180
        const val MIN_PLAYBACK_PITCH = 0.25f
        const val MAX_PLAYBACK_PITCH = 4f
        const val SYSTEM_PREPARED_VOICE_ID = "__system_voice__"
    }
}

internal fun preparedPlaybackSourceLogLine(
    source: String,
    voiceId: String?,
    speed: Float,
    pitch: Float,
): String = "source=$source voice=${voiceId ?: "system"} speed=${speed.twoDecimals()} pitch=${pitch.twoDecimals()}"

// shortcut: rounds the Float half up, where %.2f rounded its decimal expansion; a log line only.
private fun Float.twoDecimals(): String {
    val hundredths = (this * 100).roundToInt()
    val sign = if (hundredths < 0) "-" else ""
    val absolute = kotlin.math.abs(hundredths)
    return "$sign${absolute / 100}.${(absolute % 100).toString().padStart(2, '0')}"
}

/** ExoPlayer wraps the file source's FileNotFoundException; the engine only needs to know it is one. */
private fun Throwable.isMissingFile(): Boolean = generateSequence(this, Throwable::cause).any { it is FileNotFoundException }

/** RA-15: [sentences] of the chapter's [of] are read live because they changed since it was prepared. */
data class PreparedReadLive(val sentences: Int, val of: Int)

/** "End of ch." paused after [endedHref]; Play goes on from [nextHref]'s start. */
data class ChapterEndPause(val endedHref: String, val nextHref: String)
