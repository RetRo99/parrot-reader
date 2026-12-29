@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.navigator

import com.retro99.base.nowMillis
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.di.ReaderScopeLease
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.tts.FastVoices
import com.retro99.reader.ui.tts.FirstSoundHold
import com.retro99.reader.ui.tts.HeldStarts
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.ResolvedWord
import com.retro99.reader.ui.tts.SpeakWordCoordinator
import com.retro99.reader.ui.tts.SpokenTexts
import com.retro99.reader.ui.tts.SpeakWordFailure
import com.retro99.reader.ui.tts.SpeakWordState
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsSpeechRate
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.TtsVoicePreparationState
import com.retro99.reader.ui.tts.WordAudioClip
import com.retro99.reader.ui.tts.WordAudioInterruption
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.WordVoiceResolution
import com.retro99.reader.ui.tts.WebPreparedChapter
import com.retro99.reader.ui.tts.mayReusePreparedLookup
import com.retro99.reader.ui.tts.WebPreparedChapterAudio
import com.retro99.reader.ui.tts.WebKokoroVoice
import com.retro99.reader.ui.tts.WebNeuralVoice
import com.retro99.reader.ui.tts.closeWebNeuralModel
import com.retro99.reader.ui.tts.WebSupertonicVoice
import com.retro99.reader.ui.tts.voiceForBook
import com.retro99.reader.ui.tts.SUPERTONIC_VOICES
import com.retro99.reader.ui.tts.neuralVoicePackage
import com.retro99.reader.ui.tts.PacingPiece
import com.retro99.reader.ui.tts.ProductionMeter
import com.retro99.reader.ui.tts.ReadAloudPacing
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.naturalVoiceToPreload
import com.retro99.reader.ui.tts.requiresTerms
import com.retro99.reader.ui.tts.revokeWebAudioUrl
import com.retro99.reader.ui.tts.KOKORO_VOICES
import com.retro99.reader.ui.tts.WebVoiceDownload
import com.retro99.reader.ui.tts.kokoroSentencesToDrop
import com.retro99.reader.ui.tts.nextKokoroSentence
import com.retro99.reader.ui.tts.preparedPlaybackSpeed
import com.retro99.reader.ui.tts.scaledPreparedDuration
import com.retro99.reader.ui.tts.isSpeakableWordForm
import com.retro99.reader.ui.tts.prepareWordForSpeech
import com.retro99.reader.ui.tts.resolveWordVoice
import com.retro99.reader.ui.tts.BilingualHint
import com.retro99.reader.ui.tts.listenHint
import com.retro99.reader.ui.tts.listenSpoken
import com.retro99.reader.ui.tts.listenTell
import com.retro99.reader.ui.tts.listenWanted
import com.retro99.reader.ui.tts.resolveSentenceVoice
import com.retro99.base.bookLanguageCode
import com.retro99.base.ui.translate.SENTENCE_MAX_CHARS
import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.base.ui.translate.TranslationResult
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.retro99.reader.ui.audiobook.AudiobookRemoteCommands
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.playback.ListeningSource
import com.retro99.reader.ui.playback.NowPlayingInfo
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

// The speaking engine over the browser's speechSynthesis: globalThis.parrotSpeech (speech-glue.mjs).
private fun jsHasSpeech(): Boolean = js("!!globalThis.parrotSpeech")

/** Where the browser says so (Chrome, Android): the connection is cellular or the user asked to save data (QA-BUG-0195). */
private fun jsMeteredConnection(): Boolean =
    js("(() => { const c = navigator.connection || navigator.mozConnection || navigator.webkitConnection; return !!c && (c.saveData === true || c.type === 'cellular'); })()")
private fun jsListen(callback: ((String, Int) -> Unit)?) { js("globalThis.parrotSpeech && globalThis.parrotSpeech.setListener(callback)") }
private fun jsListenForNativeScroll(callback: (() -> Unit)?) { js("globalThis.parrotReader.setOnNativeScroll(callback)") }
private fun jsSentences(json: String) { js("globalThis.parrotSpeech.setSentences(json)") }
private fun jsListenTranslated(on: Boolean, voice: String?) { js("globalThis.parrotSpeech.setListen(on, voice)") }
private fun jsProvideTranslation(index: Int, original: String, text: String?) { js("globalThis.parrotSpeech.provideTranslation(index, original, text)") }
private fun jsPrepared(json: String) { js("globalThis.parrotSpeech.setPrepared(json)") }
private fun jsVoice(voice: String?, rate: Double, pitch: Double, audioSpeed: Double) {
    js("globalThis.parrotSpeech.setVoice(voice, rate, pitch, audioSpeed)")
}
private fun jsPlayFrom(index: Int) { js("globalThis.parrotSpeech.playFrom(index)") }
private fun jsPause() { js("globalThis.parrotSpeech.pause()") }
private fun jsResume() { js("globalThis.parrotSpeech.resume()") }
private fun jsVolume(volume: Double) { js("globalThis.parrotSpeech && globalThis.parrotSpeech.setVolume(volume)") }
private fun jsStop() { js("globalThis.parrotSpeech && globalThis.parrotSpeech.stop()") }
private fun jsNext() { js("globalThis.parrotSpeech.next()") }
private fun jsChapterSource(href: String, done: (String) -> Unit) {
    js("globalThis.parrotReader.chapterSource(href).then((text) => done(text || ''), () => done(''))")
}
private fun jsPrevious() { js("globalThis.parrotSpeech.previous()") }
private fun jsSpeakOnce(text: String, voice: String?, rate: Double, pitch: Double, callback: (String) -> Unit) {
    js("globalThis.parrotSpeech.speakOnce(text, voice, rate, pitch, callback)")
}
private fun jsStopOnce() { js("globalThis.parrotSpeech && globalThis.parrotSpeech.stopOnce()") }
private fun jsMark(text: String) { js("globalThis.parrotSpeech && globalThis.parrotSpeech.mark(text)") }
private fun jsVoices(callback: (String) -> Unit) { js("globalThis.parrotSpeech.voices(callback)") }
private fun jsNeural(on: Boolean, speed: Double): Int = js("globalThis.parrotSpeech.setNeural(on, speed)")
private fun jsProvide(round: Int, index: Int, url: String?, parts: String?) { js("globalThis.parrotSpeech.provide(round, index, url, parts)") }
private fun jsProvidePart(round: Int, index: Int, part: Int, url: String?) { js("globalThis.parrotSpeech.providePart(round, index, part, url)") }
private fun jsForget(round: Int, index: Int) { js("globalThis.parrotSpeech.forget(round, index)") }
private fun jsPlayOnce(url: String, callback: (String) -> Unit) { js("globalThis.parrotSpeech.playOnce(url, callback)") }

/** 1.1f as 1.1, not 1.100000023841858. */
private fun Float.exact(): Double = toString().toDouble()

/**
 * Read-aloud on web with the browser's own voices. The counterpart of Android's
 * AndroidTtsController with the system voice: the same shared page scripts cut the chapter
 * into sentences and choose the starting one, and the same rules decide start, resume, a
 * settings change, the end of a chapter. A chapter a phone prepared and backed up to Parrot
 * Cloud plays from that audio (WebPreparedChapterAudio), sentence by sentence, with the same
 * highlight and kept place; the rest is read by Kokoro or Supertonic when its pack is downloaded
 * and one of its voices chosen (WebNeuralVoice), else by the browser's voice.
 */
@Scope(ReaderScope::class)
@Scoped(binds = [TtsController::class])
class WebTtsController(
    private val bookController: BookController,
    private val getReaderSettingsUseCase: GetReaderSettingsUseCase,
    private val epubPublication: EpubPublication,
    placeStore: ReadAloudPlaceStore,
    private val readerScopeLease: ReaderScopeLease,
    private val preparedAudio: WebPreparedChapterAudio,
    private val kokoro: WebKokoroVoice,
    private val supertonic: WebSupertonicVoice,
    private val supertonicTerms: SupertonicTermsStore,
    private val nowPlaying: IosNowPlayingProvider,
) : TtsController {

    private val bookUuid = epubPublication.bookUuid
    private val serverId = epubPublication.serverId

    /** The loaded chapter's prepared lengths per sentence (null: spoken), and the speed they were made at. */
    private var preparedDurations: List<Long?> = emptyList()
    private var preparedRate = 1f

    private var bookInfo: NowPlayingInfo? = null
    private var narrationInfo: NowPlayingInfo? = null
    private var readerCount = 0
    private var playbackHold: AutoCloseable? = null
    private var reopenLanding: Job? = null
    private var reopenedPageChoice: Job? = null
    private var returningToVoice: Job? = null
    private var pendingClosedReopenPlace: Deferred<ReadAloudSentencePlace?>? = null
    private var closedSleepTimer: KeptSleepTimer? = null
    private var takeListeningChapterSleep: (() -> Boolean)? = null
    private var handOverFrom: String? = null
    private var readingOrder: List<String> = emptyList()
    private var startingOffPage: Pair<String, List<TtsSentence>>? = null

    private val book = placeStore.book(
        serverId, bookUuid, title = { bookInfo?.bookTitle }, cover = { null },
        bookType = epubPublication.bookType, language = epubPublication.language,
    )
    private val placeSaver = SentencePlaceSaver(save = { place ->
        if (pendingClosedReopenPlace != null) {
            pendingClosedReopenPlace = null // This live save supersedes the checkpoint read on open.
            reopenLanding?.cancel()
        }
        book.saveSentencePlace(place)
    })

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The kept place, read after the screen is up rather than while it is built; Listen waits for it. */
    private val resumePlaceRead = scope.async { book.savedSentencePlace() }
    private val keptPlace = KeptPlaceUse()

    /** The page follows the voice until it is turned by hand (RA-13), as on Android. */
    private val follower = ReadAloudPageFollower(
        isOnPage = { elementId -> isOnPage(elementId) },
        draw = { locator -> bookController.drawSentenceHighlight(locator) },
        clear = { bookController.clearSentenceHighlight() },
        highlight = { locator, durationMs, goToSentence, turnWithVoice, drawn ->
            bookController.followSentence(locator, durationMs, goToSentence, turnWithVoice, drawn)
        },
    )

    /** A double-tapped sentence is lit from the tap, while the voice loads (the follower lights the ones it reads); as on Android. */
    private val tappedHighlight = TappedSentenceHighlight(follower::showEarly)

    private fun sentenceLocator(href: String, elementId: String): LocatorState? {
        val page = lastLocator ?: return null
        return if (href == page.href) {
            page.copy(fragments = listOf(elementId))
        } else {
            page.copy(href = href, progression = null, position = null, totalProgression = null, fragments = listOf(elementId))
        }
    }

    /** The sentence the voice holds (playing or paused), as the page lights it; null when it holds none. */
    private fun heldSentenceLocator(): LocatorState? =
        sentence.value?.elementId?.let { id ->
            val href = narratedHref ?: lastLocator?.href ?: return null
            // A sentence of another chapter is not lit on the page shown.
            if (href.substringBefore('#') != lastLocator?.href?.substringBefore('#')) return null
            sentenceLocator(href, id)
        }

    /** The tapped sentence as the page lights it: the first part of its element the voice reads (as the follower draws it). */
    private fun tappedLocator(href: String, elementId: String): LocatorState? {
        val locator = sentenceLocator(href, elementId) ?: return null
        val loaded = sentences.takeIf { sentencesHref == href && it.isNotEmpty() } ?: return locator
        val first = loaded.firstOrNull { it.elementId == elementId } ?: return locator
        return locator.copy(readAloudChunk = readAloudChunkOf(loaded, first))
    }

    // RA-57: the page the reader moved away from the voice stays at the hand-over.
    override val keepsPageAtHandOver: Boolean get() = readerCount == 0 || !follower.isFollowing.value

    private var sentences: List<TtsSentence> = emptyList()
    private var sentencesHref: String? = null
    /** The chapter the engine was last given. */
    private var narratedHref: String? = null
    private var lastLocator: LocatorState? = null
    private val readyHref = MutableStateFlow<String?>(null)

    /** Where Play starts after a pause: the paused sentence, or the place a deliberate jump chose (QA-BUG-0724). */
    private val pausedStart = PausedPlayStart()

    /** A deliberate jump's page moves are still arriving: they are its landing, until the reader touches the page. */
    private var jumpLanding = false
    private val _playWentBack = MutableStateFlow<PlayWentBack?>(null)
    override val playWentBack: Flow<PlayWentBack?> = _playWentBack
    /** The notice goes stale once the voice reads a sentence other than the one Play resumed (QA-BUG-0724 run 2). */
    private val wentBackWatch = com.retro99.reader.ui.reader.PlayBackWatch<Triple<Int, String?, String>>()
    private fun TtsSentence.watchKey() = Triple(index, elementId, text)

    /** "End of ch.": the voice waits at the start of this chapter, wherever the page is swiped to (QA-BUG-0724). */
    private var chapterEndNext: String? = null

    /** The chapter Play would resume in: the paused sentence's, or the one "End of ch." waits to read. */
    private fun heldAt(): String? =
        chapterEndNext?.substringBefore('#') ?: narratedHref.takeIf { sentence.value != null && !isSessionRunning && !handingOver.value }

    override fun pausedAtChapterEnd(nextChapterHref: String) {
        chapterEndNext = nextChapterHref
        handOverFrom = null
        handingOver.value = false
        placeSaver.saveChapterStart(nextChapterHref, closed = readerCount == 0)
        nowPlaying.updateWebReadAloud(remote, false)
    }

    override fun onViewportResized() = follower.viewportResized()

    override fun onUserNavigation() {
        follower.readerTouchedPage()
        cancelReopenLandingForNavigation()
        _playWentBack.value = null
        jumpLanding = false
    }

    override fun onDeliberateJump() {
        val held = heldAt()
        val here = lastLocator
        // The same jump reported again (navigateKeepingAudio, then beginNavigation inside it) finds the sentence already let go.
        jumpLanding = held != null || pausedStart.hasJump
        if (!jumpLanding) return
        // With no page known yet, the first place that comes is the jump's spot.
        if (here == null) pausedStart.expectJump() else pausedStart.navigated(NavigationKind.JUMP, here, held)
        // The paused sentence is let go: Play reads from the place the jump chose, not where the voice stopped.
        stopEngine()
    }

    /** Play with no sentence held: the place a jump chose (the page goes back to it), else the page shown as before. */
    private suspend fun startFromPausedPlace(): TtsPlaybackFailureReason? {
        val readerWas = lastLocator
        val endNext = chapterEndNext
        val plan = pausedStart.playStart(endNext?.substringBefore('#'), readerWas)
        pausedStart.clear()
        chapterEndNext = null
        jumpLanding = false // Play consumes the landing: a later move with no touch is not a jump
        _playWentBack.value = null
        if (plan is PlayStart.FromJump && readerWas != null &&
            (readerWas.href != plan.spot.href || readerWas.progression != plan.spot.progression)
        ) {
            _playWentBack.value = PlayWentBack(toHref = plan.spot.href, readerWas = readerWas, toJump = true)
            wentBackWatch.arm(null)
            if (readerWas.href != plan.spot.href) awaitChapter(plan.spot.href)
            bookController.goToLocator(plan.spot)
            withTimeoutOrNull(CHAPTER_ASK_AGAIN_MS) {
                bookController.currentLocator.first { shown ->
                    shown.href == plan.spot.href && kotlin.math.abs((shown.progression ?: 0.0) - (plan.spot.progression ?: 0.0)) < 0.01
                }
            }
        }
        // "End of ch.": the voice waits at the start of the next chapter, wherever the page was swiped to.
        if (plan is PlayStart.ResumeVoice && endNext != null) {
            if (readerWas != null && readerWas.href != plan.href) {
                _playWentBack.value = PlayWentBack(toHref = plan.href, readerWas = readerWas, toJump = false)
                wentBackWatch.arm(null)
            }
            return startChapter(endNext)
        }
        return startPlayback()
    }

    /** Play on a paused sentence: the page goes back to it if the reader left it (QA-BUG-0724), then the voice goes on. */
    private fun resumeFromPause() {
        val plan = pausedStart.playStart(heldAt(), lastLocator)
        pausedStart.clear()
        jumpLanding = false // Play consumes the landing: a later move with no touch is not a jump
        val readerWas = lastLocator
        val goesBack = plan is PlayStart.ResumeVoice && readerWas != null &&
            (!follower.isFollowing.value || readerWas.href != narratedHref)
        _playWentBack.value = if (goesBack && readerWas != null) PlayWentBack(narratedHref.orEmpty(), readerWas, toJump = false) else null
        if (goesBack) wentBackWatch.arm(sentence.value?.watchKey())
        if (goesBack) followVoice()
        resume()
    }
    private var isEnabled = false

    private var voiceId: String? = null
    private var rate = 1f
    private var pitch = 1f
    private var voices: List<TtsVoice> = emptyList()
    private var defaultVoiceId: String? = null

    /** The sentence the engine holds, speaking or paused; -1 when none. */
    private var index = -1
    /** A session is on and not paused: a gap between sentences is still narration. */
    private var isSessionRunning = false
    /** A setting changed while paused: the next play starts this sentence again (TTS-F06). */
    private var restartIndex: Int? = null

    private var markJob: Job? = null

    private val playing = MutableStateFlow(false)
    private val startPending = MutableStateFlow(false)
    private val sentence = MutableStateFlow<TtsSentence?>(null)
    private val count = MutableStateFlow(0)
    private val finished = MutableSharedFlow<FinishedTtsSentence>(extraBufferCapacity = 16)
    private val completed = MutableSharedFlow<String>(extraBufferCapacity = 1)
    private val operations = MutableSharedFlow<TtsPlaybackOperation>(extraBufferCapacity = 8)
    private val preview = MutableStateFlow(TtsPreviewState.IDLE)

    // From a chapter's end to the next one's first sound, a failed start or a Stop (RA-57). Not every
    // stopEngine: the hand-over's own page move stops the engine on its way.
    private val handingOver = MutableStateFlow(false)
    override val isInChapterHandOver: Flow<Boolean> = handingOver

    override val isPlaying: Flow<Boolean> = playing
    override val isLoading: Flow<Boolean> = startPending
    override val isPlaybackStartPending: Flow<Boolean> = startPending
    override val chapterCompleted: Flow<String> = completed
    override val currentSentence: Flow<TtsSentence?> = sentence
    override val isFollowingVoice: Flow<Boolean> = combine(follower.isFollowing, sentence) { following, held ->
        following || held?.elementId == null
    }
    override val finishedSentences: Flow<FinishedTtsSentence> = finished
    override val sentenceCount: Flow<Int> = count
    override val previewState: Flow<TtsPreviewState> = preview
    // The voice a phone prepared the narrated chapter with, while its audio is what plays; the Listen panel says so.
    private val preparedVoice = MutableStateFlow<String?>(null)
    override val playingPreparedVoiceId: Flow<String?> = preparedVoice
    // Only a failed Kokoro download is told here: with the space it needed when the browser's storage was full.
    private val preparation = MutableStateFlow<TtsVoicePreparationState>(TtsVoicePreparationState.Idle)
    override val voicePreparationState: Flow<TtsVoicePreparationState> = preparation
    private val fellBack = MutableSharedFlow<TtsVoiceFallback>(extraBufferCapacity = 1)
    override val voiceFallbacks: Flow<TtsVoiceFallback> = fellBack
    private val toldFellBack = mutableSetOf<TtsVoiceFallback>()
    override val playbackOperations: Flow<TtsPlaybackOperation> = operations

    // ---- One start at a time, with exactly one outcome (Android: TtsPlaybackAttempts) ----

    private class Attempt(val id: String, val action: TtsPlaybackAction, val isRetry: Boolean, val startedAtMs: Long)

    private var active: Attempt? = null
    private var previousAttemptFailed = false
    private var attemptSerial = 0
    private val lifecycle = TtsPlaybackOperationLifecycle(scope, START_TIMEOUT_MS) {
        finishFailed(TtsPlaybackFailureReason.START_TIMEOUT)
    }

    private fun request(
        action: TtsPlaybackAction,
        onAccepted: (String) -> Unit = {},
        start: suspend () -> TtsPlaybackFailureReason?,
    ) {
        if (active != null || listening !== this) return
        val attempt = Attempt("web-${nowMillis()}-${++attemptSerial}", action, previousAttemptFailed, nowMillis())
        active = attempt
        startPending.value = true
        onAccepted(attempt.id)
        operations.tryEmit(TtsPlaybackOperation.Attempted(attempt.id, action, attempt.isRetry))
        jsMark("attempt ${action.analyticsValue}")
        lifecycle.launchRequest {
            try {
                val reason = start()
                if (active !== attempt) return@launchRequest
                // The engine's "start" finishes it; a browser that never speaks runs into the deadline.
                if (reason == null) lifecycle.armStartupTimeout() else finishFailed(reason)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                finishFailed(TtsPlaybackFailureReason.UNEXPECTED_ERROR, error)
            }
        }
    }

    private fun clearAttempt(): Attempt? {
        val attempt = active ?: return null
        active = null
        startPending.value = false
        lifecycle.cancelStartupTimeout()
        // The attempt ends here: a real start already dropped the kept place ("start" calls speechStarted before finishSucceeded);
        // a failed, timed-out or cancelled one must leave nothing armed (QA-BUG-1194 round 7).
        keptPlace.stopped()
        return attempt
    }

    private fun finishSucceeded() {
        val attempt = clearAttempt() ?: return
        previousAttemptFailed = false
        jsMark("succeeded ${attempt.action.analyticsValue}")
        operations.tryEmit(
            TtsPlaybackOperation.Succeeded(attempt.id, attempt.action, attempt.isRetry, nowMillis() - attempt.startedAtMs),
        )
    }

    private fun finishFailed(reason: TtsPlaybackFailureReason, error: Throwable? = null) {
        val attempt = clearAttempt()
        lifecycle.cancelPendingRequest()
        handOverFrom = null
        handingOver.value = false
        stopEngine()
        previousAttemptFailed = true
        scope.launch { tappedHighlight.failed(heldSentenceLocator()) }
        jsMark("failed ${reason.analyticsValue}${error?.let { " $it" }.orEmpty()}")
        operations.tryEmit(
            TtsPlaybackOperation.Failed(
                correlationId = attempt?.id ?: "web-${nowMillis()}-${++attemptSerial}",
                action = attempt?.action ?: TtsPlaybackAction.ACTIVE_PLAYBACK,
                isRetry = attempt?.isRetry ?: false,
                durationMs = attempt?.let { nowMillis() - it.startedAtMs } ?: 0L,
                reasonCode = reason,
                error = error,
            ),
        )
    }

    /** [replaced]: another double tap takes over, which is not the reader giving up (the light moves instead of going back). */
    private fun cancelActive(replaced: Boolean = false) {
        restartIndex = null
        val attempt = clearAttempt() ?: return
        lifecycle.cancelPendingRequest()
        if (!replaced) scope.launch { tappedHighlight.cancelled() }
        jsMark("cancelled ${attempt.action.analyticsValue}")
        operations.tryEmit(
            TtsPlaybackOperation.Cancelled(
                attempt.id, attempt.action, attempt.isRetry, nowMillis() - attempt.startedAtMs,
                TtsPlaybackFailureReason.OPERATION_CANCELLED,
            ),
        )
    }

    // ---- The engine ----

    private fun onEngineEvent(event: String, at: Int) {
        when (event) {
            "sentence" -> {
                index = at
                // A sentence that follows the one that just finished goes on by itself; any other start (Play, a jump) may hold for a slow voice.
                releaseHeld(heldStarts.started(at, lastFinished)) // a skip lets a held piece go to the page, which may ask for it again
                lastFinished = HeldStarts.NO_SENTENCE
                if (neural != null) neuralWants(at)
                if (listenOn) listenWants(at)
                val current = sentences.getOrNull(at)
                sentence.value = current
                if (current != null && wentBackWatch.onSentence(current.watchKey())) _playWentBack.value = null
                placeSaver.onSentenceStarted(narratedHref, current, closed = readerCount == 0)
                if (readerCount == 0 || reopenLanding?.isActive == true) return
                val id = current?.elementId ?: return
                val locator = lastLocator ?: return
                markJob?.cancel()
                val href = narratedHref ?: locator.href
                markJob = scope.launch {
                    val controller = bookController as? IosBookController
                    controller?.spokenText = current.text
                    // Not an old sentence coming up while a tapped one loads (the light would go back to it and forth again).
                    val draws = sentenceLocator(href, id)?.let { tappedHighlight.started(it, startPending = active != null) } ?: true
                    try {
                        if (!draws) return@launch
                        val pageChoice = reopenedPageChoice
                        follower.onSentence(
                            sentence = if (href == locator.href) {
                                locator.copy(fragments = listOf(id))
                            } else {
                                locator.copy(href = href, progression = null, position = null, totalProgression = null, fragments = listOf(id))
                            }.copy(readAloudChunk = sentences.takeIf { sentencesHref == href }?.let { readAloudChunkOf(it, current) }),
                            pageHref = locator.href,
                            // shortcut: speechSynthesis gives no duration before it speaks, so the
                            // turn of a sentence cut by the page end is timed on an estimate.
                            durationMs = preparedDurations.getOrNull(at)?.let { scaledPreparedDuration(it, preparedPlaybackSpeed(preparedRate, rate)) }
                                ?: (current.text.length * MS_PER_CHARACTER / rate).toLong(),
                            keepReaderPage = pageChoice != null,
                        )
                        // A newer reopen can choose a page while this draw is suspended.
                        if (reopenedPageChoice === pageChoice) reopenedPageChoice = null
                    } finally {
                        // Narration's marks share the call and need it null (switching back to it).
                        controller?.spokenText = null
                    }
                }
            }
            "start" -> {
                keptPlace.speechStarted() // system, prepared and neural audio all say "start" through the same glue
                handOverFrom = null
                handingOver.value = false
                playing.value = true
                nowPlaying.updateWebReadAloud(remote, true)
                if (active != null) jsMark("read-aloud transport started playing=${nowPlaying.isPlaying.value}")
                finishSucceeded()
            }
            "need" -> neuralWants(at)
            // A sentence waited too long for the model's audio and the browser voice read it.
            "late" -> { partsAbandoned += at; tellFellBack(TtsVoiceFallback.TOO_SLOW) }
            "finished" -> { lastFinished = at; sentences.getOrNull(at)?.let { finished.tryEmit(FinishedTtsSentence(narratedHref, it)) } }
            "paused" -> {
                playing.value = false
                placeSaver.flush()
                nowPlaying.updateWebReadAloud(remote, false)
            }
            "stopped" -> placeSaver.flush()
            "chapterEnd" -> {
                endSpeech()
                handingOver.value = true
                // The voice's chapter: the page may show another (RA-57).
                val href = narratedHref ?: lastLocator?.href ?: return chapterHandOverEnded()
                handOverFrom = href
                val listeners = completed.subscriptionCount.value
                jsMark("read-aloud chapter ended with readers=$readerCount listeners=$listeners next=${nextChapter(href) != null}")
                // A reopened reader can still be setting up its chapter listener.
                if (readerCount == 0 || listeners == 0) continueWithoutPage(href) else completed.tryEmit(href)
            }
            "error" -> finishFailed(TtsPlaybackFailureReason.PLAYER_ERROR)
        }
    }

    private fun endSpeech() {
        returningToVoice?.cancel()
        markJob?.cancel() // a mark still on its way must not turn a page after a stop
        index = -1
        neuralJob?.cancel()
        dropHeld()
        isSessionRunning = false
        resumeAfterPreview = false
        playing.value = false
        preparedVoice.value = null
        sentence.value = null
    }

    private fun releasePlayback() {
        reopenedPageChoice = null
        if (isReadingThisBook()) reopenLanding?.cancel()
        nowPlaying.releaseWebReadAloud(remote, narrationInfo.takeIf { readerCount > 0 })
        narrationInfo = null
        val hold = playbackHold
        playbackHold = null
        hold?.close()
    }

    private fun stopEngine(keepTransport: Boolean = false) {
        if (listening === this) jsStop()
        placeSaver.flush()
        endSpeech()
        if (!keepTransport) releasePlayback()
    }

    /** The voice and speed for what is spoken; prepared audio plays at the phones' speed for it. */
    private fun sendVoice() {
        jsVoice(voiceId, rate.exact(), pitch.exact(), preparedPlaybackSpeed(preparedRate, rate).exact())
        sendListen()
    }

    // ---- Listen translated: the engine speaks the translation of each sentence; the highlight stays on the original ----

    private val bilingualHintFlow = MutableSharedFlow<BilingualHint>(extraBufferCapacity = 4)
    private var listenTranslator: SentenceTranslator? = null
    private var listenFrom = ""
    private var listenTo = ""
    private var listenOn = false
    private var listenVoiceUri: String? = null
    private var listenSetup: Job? = null
    private val listenAsked = mutableMapOf<Int, Job>()
    private val listenHinted = mutableSetOf<BilingualHint>()

    override val readsTranslations: Boolean get() = jsHasSpeech()
    override val readsBilingual: Boolean get() = false
    override val bilingualHints: Flow<BilingualHint> = bilingualHintFlow

    private fun tellListenHint(hint: BilingualHint) { if (listenHinted.add(hint)) bilingualHintFlow.tryEmit(hint) }

    /** The engine's translations were dropped (new sentences, mode or voice): so are ours. */
    private fun forgetListenWork() {
        listenAsked.values.forEach { it.cancel() }
        listenAsked.clear()
    }

    /** [prefetch]: also start the sentence held, a change made while reading (a start asks for its own at its "sentence" event). */
    private fun sendListen(prefetch: Boolean = false) {
        if (listening !== this) return
        forgetListenWork()
        jsListenTranslated(listenOn, listenVoiceUri)
        if (prefetch && listenOn && index >= 0) listenWants(index)
    }

    /** The translation of the sentence starting and two after it, one job each; an answer reaches the engine with the sentence it was made for. */
    private fun listenWants(at: Int) {
        val translator = listenTranslator ?: return
        val texts = sentences
        for (i in listenWanted(at, texts.lastIndex, listenAsked.keys)) {
            val original = texts[i].text
            listenAsked[i] = scope.launch {
                val result = translator.translate(original.take(SENTENCE_MAX_CHARS), listenFrom, listenTo)
                listenHint(result)?.let(::tellListenHint)
                jsMark("listen translated $i ${if (result is TranslationResult.Text) "ok" else "none"}")
                val spoken = listenSpoken(result)
                if (spoken == null) listenAsked.remove(i)
                if (listenTell(spoken, i, index)) jsProvideTranslation(i, SpokenTexts.spoken(bookUuid, original), spoken)
            }
        }
    }

    override fun setBilingual(translator: SentenceTranslator?, from: String?, to: String?, translationOnly: Boolean) {
        listenSetup?.cancel()
        listenHinted.clear()
        // Only Listen translated is read aloud on the web (readsBilingual is false); bilingual stays as it was, the sentence read as it is.
        val wanted = translator != null && from != null && to != null && translationOnly &&
            bookLanguageCode(from) != bookLanguageCode(to)
        if (!wanted) {
            listenOn = false
            listenTranslator = null
            sendListen(prefetch = true)
            return
        }
        listenSetup = scope.launch {
            val voice = resolveSentenceVoice(to!!, null, loadedVoices(), defaultVoiceId)
            if (voice == null) tellListenHint(BilingualHint.NoVoice)
            listenTranslator = translator
            listenFrom = from!!
            listenTo = to
            listenVoiceUri = voice?.id
            listenOn = voice != null
            sendListen(prefetch = true)
        }
    }

    private suspend fun loadedVoices(): List<TtsVoice> {
        if (voices.isEmpty()) availableVoices()
        return voices
    }

    // ---- The chosen downloaded voice: the sentence asked for and two ahead, one at a time, for the engine's round ----

    private var neural: WebNeuralVoice? = null
    private var neuralRound = 0
    private var neuralJob: Job? = null
    private var neuralLoadJob: Job? = null
    private val neuralMade = mutableSetOf<Int>()
    private val neuralUrls = mutableMapOf<Int, MutableList<String>>()
    // QA-BUG-3014: a long sentence a slow voice makes in parts: the parts of each sentence made, and the speech each part took.
    private val neuralParts = mutableMapOf<Int, List<String>>()
    private val neuralPartMs = mutableMapOf<Pair<Int, Int>, Long>()
    /** Voices seen fast this session: the meter starts afresh at every Play, a fast voice must not pay a first cut each time. */
    private val fastVoices = FastVoices()
    /** Sentences the browser voice took over (a part came too late): their remaining parts can never play and are not made. */
    private val partsAbandoned = mutableSetOf<Int>()
    private var neuralFrom = 0

    // QA-BUG-3003: how fast the voice makes speech, from the sentences it made; a slow one holds the first sound and looks ahead further.
    private val production = ProductionMeter()
    private val neuralSpeechMs = mutableMapOf<Int, Long>()
    /** A start (not a sentence going on by itself) is held back for a slow voice: what is wanted and held is [heldStarts]'s bookkeeping. */
    private val heldStarts = HeldStarts()
    private var lastFinished = HeldStarts.NO_SENTENCE
    private var holdJob: Job? = null
    private var holdPlan = FirstSoundHold()
    private var heldAt = -1
    private var heldFirstSec = 0.0
    private val heldUrls = mutableMapOf<Int, String>()

    /** Hands the held audio to the page now: the time is up, Pause, or a skip. The page gets every piece it asks for. */
    private fun releaseHeld(sentences: List<Int>) {
        for (held in sentences) heldUrls.remove(held)?.let { provideSentence(neuralRound, held, it) }
        if (sentences.isNotEmpty()) jsMark("pacing.release ${sentences.joinToString()}")
    }

    /** A Stop or a new round: the page forgets its pieces itself, so nothing is handed over. */
    private fun dropHeld(keepWanted: Boolean = false) {
        holdJob?.cancel()
        holdJob = null
        heldStarts.clear(keepWanted)
        heldUrls.clear()
    }

    /** The sentence's first audio to the page, with the texts of its parts when it is made in parts. */
    private fun provideSentence(round: Int, i: Int, url: String?) =
        jsProvide(round, i, url, neuralParts[i]?.takeIf { it.size > 1 }?.let { parts -> buildJsonArray { parts.forEach { add(JsonPrimitive(it)) } }.toString() })

    private fun playerSpeed(): Double = TtsSpeechRate.playerSpeed(voiceId, rate).toDouble()

    /** The one job that ends the hold at its time, which [holdPlan] moves each time a piece is finished. */
    private fun startHoldJob(round: Int) {
        holdJob?.cancel()
        holdJob = scope.launch {
            while (isActive && round == neuralRound && holdPlan.deadlineMs - nowMillis() > 0L) delay(minOf(holdPlan.deadlineMs - nowMillis(), HOLD_SLICE_MS))
            if (isActive && round == neuralRound) releaseHeld(heldStarts.release())
        }
    }
    /** Per sentence of the engine's chapter: whether a phone prepared its audio (a downloaded voice never makes those). */
    private var preparedAt: List<Boolean> = emptyList()

    private fun isPrepared(at: Int) = preparedAt.getOrNull(at) == true

    // ---- Work that Play would otherwise wait for, started when the reader is open with read-aloud on ----

    private var preloadJob: Job? = null

    private var preloadPackage: NeuralVoicePackage? = null

    /**
     * The chosen natural voice's pack, when already installed (and its terms accepted): its model loads now, so Play
     * does not wait for it. One rule for every pack (naturalVoiceToPreload); loads only what is kept, never downloads.
     * A load of one pack closes the other's model itself (OneNeuralModel); a switch to another pack cancels this one.
     */
    private fun preloadNaturalVoice() {
        val voice = neuralVoice(voiceId)
        if (!isEnabled || voice == null || voice.isLoaded || preloadJob?.isActive == true) return
        val chosen = voiceId.neuralVoicePackage() ?: return
        preloadPackage = chosen
        preloadJob = scope.launch {
            val pack = naturalVoiceToPreload(
                readAloudOn = isEnabled,
                previewIdle = preview.value == TtsPreviewState.IDLE,
                voiceId = voiceId,
                isInstalled = voice.isDownloaded(),
                termsAccepted = !chosen.requiresTerms || supertonicTerms.hasAcceptedCurrentTerms(),
            )
            if (pack != null && pack == voiceId.neuralVoicePackage()) voice.load()
        }
    }

    /** A chapter's prepared-audio lookup, begun when its sentences became known (it can wait on the cloud). */
    private class PreparedLookup(val href: String, val sentences: List<TtsSentence>, val startedAt: Long, val result: Deferred<Pair<String, WebPreparedChapter?>>)

    private var preparedLookup: PreparedLookup? = null

    private fun prefetchPrepared(href: String, chapter: List<TtsSentence>) {
        val kept = preparedLookup
        if (kept != null && kept.href == href && kept.sentences == chapter && nowMillis() - kept.startedAt < PREFETCH_FRESH_MS) return
        kept?.result?.cancel() // a replaced lookup is not left running
        preparedLookup = PreparedLookup(
            href, chapter, nowMillis(),
            scope.async { preparedAudio.lookup(bookUuid, serverId, href, SpokenTexts.forChapter(bookUuid, chapter)) },
        )
    }

    private fun neuralVoice(id: String?): WebNeuralVoice? = neuralVoice(id.neuralVoicePackage())

    private fun neuralVoice(voicePackage: NeuralVoicePackage?): WebNeuralVoice? = when (voicePackage) {
        NeuralVoicePackage.KOKORO -> kokoro
        NeuralVoicePackage.SUPERTONIC -> supertonic
        // artur is not wired on the web (no voice listed): onnxruntime-web could run it, nothing loads it yet.
        // The speech server is not on the web (its own pipeline here, and the browser needs CORS on the server): no voice is listed.
        NeuralVoicePackage.PIPER_SL_ARTUR, NeuralVoicePackage.ENDPOINT, null -> null
    }

    /**
     * The chosen downloaded voice reads what has no prepared audio when its pack is kept: at once
     * when loaded; else the start never waits for its first load (up to ~16 s), the browser voice
     * or prepared audio reads meanwhile and the voice takes over when the load is done.
     */
    private fun startNeuralWhenReady() {
        // During a preview its model is the one open: the reading voice loads when it ends (previewEnded).
        if (preview.value != TtsPreviewState.IDLE) return
        val chosen = neuralVoice(voiceId)
        val wanted = chosen?.takeUnless { sentences.indices.all(::isPrepared) }
        startNeural(wanted?.takeIf { it.isLoaded })
        // The browser voice chosen: the model goes. (A load closes the other model itself: OneNeuralModel.)
        if (chosen == null) {
            neuralLoadJob?.cancel()
            scope.launch { closeWebNeuralModel() }
        }
        if (wanted == null || wanted.isLoaded) return
        val round = neuralRound
        neuralLoadJob?.cancel()
        neuralLoadJob = scope.launch {
            if (!wanted.isDownloaded()) return@launch
            val loaded = wanted.load()
            if (round != neuralRound) return@launch
            if (!loaded) return@launch tellFellBack()
            startNeural(wanted, keepStart = true)
            if (index >= 0) neuralWants(index + 1)
        }
    }

    /** Once per reader and reason: the downloaded voice could not load or make a sentence, or stalled, and the browser voice reads instead. */
    private fun tellFellBack(reason: TtsVoiceFallback = TtsVoiceFallback.COULD_NOT_START) {
        fastVoices.fellBack(voiceId) // what was seen of this voice's speed does not hold on the backend it fell back to
        if (toldFellBack.add(reason)) fellBack.tryEmit(reason)
    }

    /** A new round in the engine (after its sentences are set): what the voice made before is dropped. */
    private fun startNeural(voice: WebNeuralVoice?, keepStart: Boolean = false) {
        neuralJob?.cancel()
        neuralJob = null
        dropHeld(keepStart) // keepStart: the model loaded after Play, the start still waits for its first audio (QA-BUG-3013)
        production.reset()
        neuralSpeechMs.clear()
        neuralParts.clear()
        neuralPartMs.clear()
        partsAbandoned.clear()
        neuralUrls.values.flatten().forEach(::revokeWebAudioUrl)
        neuralUrls.clear()
        neuralMade.clear()
        neural = voice
        neuralRound = jsNeural(voice != null, TtsSpeechRate.playerSpeed(voiceId, rate).exact())
        if (voice != null) jsMark("${voice.name} on")
    }

    private fun msPerCharNow() = (production.msPerChar ?: (ReadAloudPacing.DEFAULT_MS_PER_CHAR / rate.coerceAtLeast(0.1f))) / playerSpeed()

    /** The pieces after [at] that the voice looks at: from the measured speech, else the text. */
    private fun pacingView(at: Int): List<PacingPiece> = ReadAloudPacing.view(
        at + 1, sentences.size, ReadAloudPacing.MAX_LOOKAHEAD, msPerCharNow(),
        chars = { sentences[it].text.count { c -> !c.isWhitespace() } }, speechMs = { neuralSpeechMs[it]?.let { ms -> (ms / playerSpeed()).toLong() } },
        ready = { isPrepared(it) || it in neuralMade },
        estimateMs = { chars -> production.estimateSpeechMs(chars)?.let { (it / playerSpeed()).toLong() } },
    )

    /** The parts sentence [j] is (or will be) made in: as made, else as the rule cuts it now. */
    private fun partsOf(j: Int, voice: String? = voiceId): List<String> = neuralParts[j]
        ?: ReadAloudPacing.cutsFor(SpokenTexts.spoken(bookUuid, sentences[j].text), production.fast || voice in fastVoices, production.workSlope, production.settled)

    /** What the hold weighs, piece by piece as they will really be made: the rest of sentence [at]'s parts, then the parts of the next [count] sentences. */
    private fun holdPieces(at: Int, count: Int): List<PacingPiece> {
        val pieces = (1 until partsOf(at).size).map { at to it } +
            (at + 1..minOf(at + count, sentences.lastIndex)).flatMap { j -> partsOf(j).indices.map { j to it } }
        return ReadAloudPacing.view(
            0, pieces.size, pieces.size, msPerCharNow(),
            chars = { partsOf(pieces[it].first)[pieces[it].second].count { c -> !c.isWhitespace() } },
            speechMs = { neuralPartMs[pieces[it]]?.let { ms -> (ms / playerSpeed()).toLong() } },
            ready = { isPrepared(pieces[it].first) || pieces[it] in neuralPartMs },
            estimateMs = { chars -> production.estimateSpeechMs(chars)?.let { (it / playerSpeed()).toLong() } },
        )
    }

    /** QA-BUG-3011: what a hold decision used, per piece ahead (speech taken in ms, r when already made). Stays in the code. */
    private fun pacingDetail(at: Int, count: Int): String = holdPieces(at, count).joinToString(" ") { "${(it.speechSec * 1000).toLong()}ms${if (it.ready) "r" else ""}" }

    /** The held first sound's wait, decided again now that a piece is finished (the estimate gets better with every piece). */
    private fun redecideHold() {
        if (!heldStarts.isHolding) return
        holdPlan.decide(nowMillis(), heldFirstSec, holdPieces(heldAt, aheadFor(heldAt)), production.workSlope, playerSpeed(), production.settled)
        jsMark("pacing.hold $heldAt re-decided rate=${production.rate} settled=${production.settled} holdMs=${holdPlan.deadlineMs - nowMillis()} pieces=${pacingDetail(heldAt, aheadFor(heldAt))}")
    }

    /** How many sentences past [at] to make: the old two, more when a long one waits just past them and the voice is slow. */
    private fun aheadFor(at: Int): Int =
        ReadAloudPacing.lookaheadCount(pacingView(at), production.rate, KOKORO_AHEAD, ReadAloudPacing.MAX_LOOKAHEAD, playerSpeed())

    private fun neuralWants(at: Int) {
        if (index < 0) return
        val reader = neural ?: return
        neuralFrom = at
        // A long chapter's audio is let go a few sentences behind; a skip back makes it again.
        for (behind in kokoroSentencesToDrop(at, KOKORO_BEHIND, neuralMade)) {
            forgetMade(behind)
        }
        if (neuralJob?.isActive == true) return
        val round = neuralRound
        val texts = sentences
        val voice = voiceId
        val atRate = rate
        neuralJob = scope.launch {
            while (isActive && round == neuralRound) {
                val i = nextKokoroSentence(neuralFrom, aheadFor(neuralFrom), texts.lastIndex, neuralMade, ::isPrepared) ?: break
                // A slow voice makes a long sentence in parts (QA-BUG-3014): the first sounds while the rest is made.
                val parts = partsOf(i, voice)
                neuralParts[i] = parts
                if (parts.size > 1) jsMark("pacing.parts $i n=${parts.size} chars=${parts.joinToString("/") { it.length.toString() }} why=${if (production.rate == null) "unknown" else "slow"}")
                val started = nowMillis()
                val url = reader.synthesize(parts[0], voice, atRate, epubPublication.language)
                if (!isActive || round != neuralRound) { url?.let(::revokeWebAudioUrl); break }
                // Let go while it was being made (the reader moved on): it is made again on a skip back.
                if (i < neuralFrom - KOKORO_BEHIND) { url?.let(::revokeWebAudioUrl); neuralParts.remove(i); continue }
                neuralMade += i
                if (url != null) neuralUrls.getOrPut(i) { mutableListOf() } += url else tellFellBack()
                jsMark("${reader.name} ${if (url != null) "made" else "failed"} $i in ${nowMillis() - started} ms")
                val speechMs = reader.lastSpeechMs
                if (url != null && speechMs != null) {
                    neuralSpeechMs[i] = speechMs
                    neuralPartMs[i to 0] = speechMs
                    recordMade(parts[0], speechMs, started)
                    jsMark("pacing.rate $i speechMs=$speechMs workMs=${nowMillis() - started} rate=${production.rate}")
                }
                // A start waits for this sentence: a slow voice makes the ones ahead first, so no long one leaves silence mid-speech.
                // The wait is decided now and again as each piece is finished (send-back 1).
                var holdsIt = false
                if (url != null && speechMs != null) {
                    val wantedSentence = heldStarts.wantedSentence
                    if (heldStarts.wantsHold(i)) {
                        if (wantedSentence != i) jsMark("pacing.moved wanted=$wantedSentence first=$i") // the start's own sentence got no audio (QA-BUG-3013)
                        heldFirstSec = speechMs / playerSpeed() / 1000.0
                        holdPlan = FirstSoundHold()
                        holdPlan.decide(nowMillis(), heldFirstSec, holdPieces(i, aheadFor(i)), production.workSlope, playerSpeed(), production.settled)
                        val holdMs = holdPlan.deadlineMs - nowMillis()
                        jsMark("pacing.hold $i rate=${production.rate} settled=${production.settled} holdMs=$holdMs ahead=${aheadFor(i)} first=${parts[0].count { !it.isWhitespace() }}c/${(heldFirstSec * 1000).toLong()}ms pieces=${pacingDetail(i, aheadFor(i))}")
                        if (holdMs > 0L) {
                            heldAt = i
                            heldStarts.hold(i)
                            heldUrls[i] = url
                            startHoldJob(round)
                            holdsIt = true
                        }
                    } else redecideHold()
                }
                if (!holdsIt) provideSentence(round, i, url)
                // The rest of the sentence's parts, one after the other: each handed over as it is made, null when it could not be.
                if (url != null && parts.size > 1) makeParts(reader, round, i, parts, voice, atRate)
            }
        }
    }

    /** Parts 1.. of sentence [i], made in turn and given to the page as each is done; the first one that fails ends it (the browser voice says the rest). */
    private suspend fun CoroutineScope.makeParts(reader: WebNeuralVoice, round: Int, i: Int, parts: List<String>, voice: String?, atRate: Float) {
        for (k in 1 until parts.size) {
            if (i in partsAbandoned) return
            val started = nowMillis()
            val url = reader.synthesize(parts[k], voice, atRate, epubPublication.language)
            if (round != neuralRound || !isActive || i in partsAbandoned) { url?.let(::revokeWebAudioUrl); return }
            // The reader went past the sentence (a skip): the rest of it is not made, and it is made whole again if the reader comes back.
            if (index > i || i < neuralFrom - KOKORO_BEHIND) { url?.let(::revokeWebAudioUrl); return forgetMade(i) }
            if (url != null) neuralUrls.getOrPut(i) { mutableListOf() } += url else tellFellBack()
            val speechMs = reader.lastSpeechMs
            jsMark("pacing.part $i/$k ${if (url != null) "made" else "failed"} chars=${parts[k].length} in ${nowMillis() - started} ms speechMs=$speechMs")
            if (url != null && speechMs != null) {
                neuralPartMs[i to k] = speechMs
                neuralSpeechMs[i] = (neuralSpeechMs[i] ?: 0L) + speechMs
                recordMade(parts[k], speechMs, started)
            }
            jsProvidePart(round, i, k, url)
            if (url == null) return
            redecideHold()
        }
    }

    /** Sentence [j]'s audio is let go (far behind the reader, or its parts no longer wanted): every part's address is revoked, a skip back makes it again. */
    private fun forgetMade(j: Int) {
        neuralMade -= j
        neuralUrls.remove(j)?.forEach(::revokeWebAudioUrl)
        neuralParts.remove(j)
        partsAbandoned -= j // let go: a return to it makes it again, parts and all
        neuralPartMs.keys.removeAll { it.first == j }
        jsForget(neuralRound, j)
    }

    private fun recordMade(text: String, speechMs: Long, startedAt: Long) {
        production.record(text.count { !it.isWhitespace() }, speechMs, nowMillis() - startedAt)
        fastVoices.update(voiceId, production)
    }

    /** How the sleep timer sees and pauses this session. */
    private val remote = object : AudiobookRemoteCommands {
        override fun play() {
            val next = chapterEndNext
            if (next != null) continueToChapter(next) else resume()
        }
        override fun pause() = this@WebTtsController.pause()
        override fun skipForward() = Unit
        override fun skipBackward() = Unit
        override fun nextTrack() = Unit
        override fun previousTrack() = Unit
    }

    private fun playAt(at: Int) {
        pausedStart.clear() // a reading starts here: nothing of an earlier pause is held (QA-BUG-0724)
        chapterEndNext = null
        jumpLanding = false
        isSessionRunning = true
        if (nowPlaying.readAloud !== remote) {
            bookInfo?.let { info ->
                narrationInfo = nowPlaying.nowPlayingInfo.value?.takeIf {
                    epubPublication.hasMediaOverlays && it.bookUuid == bookUuid && it.source == ListeningSource.Narration
                }
                nowPlaying.claimWebReadAloud(
                    remote, info, stop = ::stop,
                    running = { isSessionRunning || handingOver.value },
                    volume = { jsVolume(it.exact()) },
                    setRate = ::setRate,
                    setChapterTimer = { takeListeningChapterSleep = it },
                )
            }
        }
        sendVoice()
        jsPlayFrom(at)
    }

    override fun isReadingThisBook(): Boolean = nowPlaying.readAloud === remote

    override fun readerOpened(info: NowPlayingInfo) {
        bookInfo = info
        if (readerCount++ != 0) return
        reopenedPageChoice = null
        val rejoining = playbackHold != null
        playbackHold?.close()
        playbackHold = null
        if (rejoining) placeSaver.consumeClosedPlace()
        val hadLocator = lastLocator != null
        val freshPlace = resumePlaceRead.takeUnless { rejoining }
        pendingClosedReopenPlace = freshPlace
        reopenLanding = scope.launch {
            val saved = freshPlace?.await()?.takeIf { it.closed }
            if (!rejoining && saved == null) return@launch
            withTimeoutOrNull(CHAPTER_READY_TIMEOUT_MS) {
                bookController.currentLocator.drop(if (hadLocator) 1 else 0).first()
            } ?: return@launch
            if (rejoining) {
                // A detached chapter can still be loading when the reader's page appears.
                handingOver.first { !it }
                if (!isReadingThisBook()) return@launch
                val href = chapterEndNext ?: narratedHref ?: return@launch
                if (!awaitChapter(href)) return@launch
                if (!isReadingThisBook() || href != (chapterEndNext ?: narratedHref)) return@launch
                val held = sentence.value ?: return@launch
                landOnSentence(href, held, lit = true)
            } else if (saved != null) {
                val place = closedPlaceToLand(saved, book.otherDeviceReadAtMs()) ?: return@launch
                if (isReadingThisBook() || !awaitChapter(place.href)) return@launch
                val held = bookController.getChapterSentences().firstOrNull { it.elementId == place.elementId }
                if (!isReadingThisBook() && held != null) {
                    landOnSentence(place.href, held, lit = false)
                    consumeClosedReopenPlace()
                }
            }
        }
    }

    private fun cancelReopenLandingForNavigation() {
        returningToVoice?.cancel()
        // The landing had no sentence to hand to the follower yet. Keep the user's page
        // when the live voice supplies one, so it can then offer Back to listening.
        val landing = reopenLanding
        if (landing?.isActive == true && isReadingThisBook()) reopenedPageChoice = landing
        consumeClosedReopenPlace()
        landing?.cancel()
    }

    // A successful landing or the reader choosing a different place uses up the closed marker.
    private fun consumeClosedReopenPlace() {
        val place = pendingClosedReopenPlace ?: return
        pendingClosedReopenPlace = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            place.await()?.takeIf { it.closed }?.let { book.saveSentencePlace(it.copy(closed = false)) }
        }
    }

    private suspend fun landOnSentence(href: String, held: TtsSentence, lit: Boolean) {
        val id = held.elementId ?: return
        val controller = bookController as? IosBookController
        controller?.spokenText = held.text
        try {
            val locator = sentenceLocator(href, id) ?: return
            follower.landOn(locator.copy(readAloudChunk = readAloudChunkOf(sentences, held)), 0L)
            if (!lit) follower.unlight()
        } finally {
            controller?.spokenText = null
        }
    }

    override fun readerClosed() {
        if (--readerCount != 0) return
        returningToVoice?.cancel()
        reopenLanding?.cancel()
        pendingClosedReopenPlace = null
        markJob?.cancel()
        if (!isReadingThisBook()) return
        playbackHold = readerScopeLease.retain(bookUuid)
        val next = chapterEndNext
        if (next != null) placeSaver.saveChapterStart(next, closed = true)
        else placeSaver.onSentenceStarted(narratedHref, sentence.value, closed = true)
        placeSaver.flush()
        scope.launch {
            if (readerCount == 0 && listening === this@WebTtsController) bookController.clearSentenceHighlight()
        }
        stopWord()
        stopPreview()
        handOverFrom?.let { href ->
            // The reader's chapter job may have been waiting on its page. Resume the same
            // transition from the publication, now without the page.
            cancelChapterStart()
            continueWithoutPage(href)
        }
        jsMark("read-aloud kept after reader close playing=${nowPlaying.isPlaying.value}")
    }

    override fun keepSleepTimerAfterClose(timer: KeptSleepTimer) {
        closedSleepTimer = timer
    }

    override fun sleepTimerKeptWhileClosed(): KeptSleepTimer? =
        closedSleepTimer.also { closedSleepTimer = null }

    init {
        if (jsHasSpeech()) {
            stopForPublicationChange()
            jsListen(::onEngineEvent)
            jsListenForNativeScroll { if (listening === this) cancelReopenLandingForNavigation() }
            listening = this
        }

        scope.launch {
            book.leftLibrary.first()
            placeSaver.stop()
            book.clearSentencePlace()
            stop()
        }

        scope.launch {
            bookController.currentLocator.collect { locator ->
                val previous = lastLocator
                lastLocator = locator
                if (listening !== this@WebTtsController || readerCount == 0) return@collect
                pausedStart.navigated(if (jumpLanding) NavigationKind.JUMP else NavigationKind.SWIPE, locator, heldAt())
                if (shouldReloadTtsChapter(
                        previousHref = previous?.href,
                        newHref = locator.href,
                        narratedHref = narratedHref.takeIf { sentence.value != null } ?: chapterEndNext,
                        pendingOffPageHref = startingOffPage?.first,
                    )
                ) {
                    sentences = emptyList()
                    sentencesHref = null
                    stopEngine(keepTransport = handingOver.value)
                    if (isEnabled) loadChapterSentences()
                }
                // Back in the voice's chapter: its page may be new, without the sentence marks the highlight needs (as Android).
                if (sentence.value != null && locator.href == narratedHref && previous?.href != narratedHref) {
                    bookController.getChapterSentences()
                }
                readyHref.value = locator.href
                // A tapped sentence that is loading and no longer on the page shown loses its early light.
                scope.launch { tappedHighlight.pageMoved(locator.href) { id -> isOnPage(id) } }
                if (sentence.value != null && reopenLanding?.isActive != true) {
                    follower.onPageShown(pageHref = locator.href, narratedHref = narratedHref)
                }
            }
        }

        scope.launch {
            // A touch on the page ends a jump's landing: what the reader moves to next is a swipe (QA-BUG-0724).
            bookController.pageTouches.collect {
                follower.readerTouchedPage()
                returningToVoice?.cancel()
                if (handingOver.value) cancelReopenLandingForNavigation()
                jumpLanding = false
                _playWentBack.value = null
            }
        }

        scope.launch {
            val settings = getReaderSettingsUseCase().first()
            rate = TtsSpeechRate.coerce(settings.ttsRate)
            pitch = settings.ttsPitch
        }
    }

    // A browser without speechSynthesis has nothing to read with: read-aloud is not offered.
    override suspend fun hasReadableContent(): Boolean = jsHasSpeech() && bookController.hasReadableContent()

    override suspend fun availableVoices(): List<TtsVoice> {
        if (!jsHasSpeech()) return emptyList()
        val json = suspendCancellableCoroutine { continuation ->
            jsVoices { list -> if (continuation.isActive) continuation.resume(list) }
        }
        val listed = Json.parseToJsonElement(json).jsonArray.map { it.jsonObject }
        defaultVoiceId = listed.firstOrNull { it.getValue("isDefault").jsonPrimitive.boolean }
            ?.getValue("id")?.jsonPrimitive?.content
        voices = listed.map { voice ->
            fun text(key: String) = voice.getValue(key).jsonPrimitive.content
            // Named as Android names a system voice: "Language (Region) · voice".
            val label = if (text("region").isBlank()) text("language") else "${text("language")} (${text("region")})"
            TtsVoice(
                id = text("id"),
                name = "$label · ${text("name")}",
                locale = text("lang"),
                requiresNetwork = !voice.getValue("local").jsonPrimitive.boolean,
                // A browser's voices have real names: the shared sheet titles the row with it.
                regionLabel = text("region"),
                ownName = text("name"),
            )
        }.sortedBy { voice -> voice.name }
        // The downloaded voices, when the web can offer them: the shared Voices sheet shows their cards, sizes and downloads.
        return voices + offered(kokoro, KOKORO_VOICES) + offered(supertonic, SUPERTONIC_VOICES)
    }

    private suspend fun offered(voice: WebNeuralVoice, rows: List<TtsVoice>): List<TtsVoice> {
        val offer = runCatching { voice.offer() }.getOrNull() ?: return emptyList()
        return rows.map { row -> row.copy(isDownloaded = offer.isDownloaded, downloadSizeBytes = offer.sizeBytes) }
    }

    private fun forThisBook(voiceId: String?) =
        voiceForBook(voiceId, epubPublication.language, { voices }, { defaultVoiceId })

    override fun selectVoice(voiceId: String?) {
        val resolved = forThisBook(voiceId)
        val changed = this.voiceId != resolved
        this.voiceId = resolved
        // Switched to another pack or the browser voice while a pack was loading: that load stops. A model already loaded is let go as before
        // (the next start with the browser voice chosen closes it, startNeuralWhenReady); no new unload rule.
        if (voiceId.neuralVoicePackage() != preloadPackage) preloadJob?.cancel()
        preloadNaturalVoice()
        if (changed) onSettingsChanged()
    }

    override fun setRate(rate: Float) {
        this.rate = TtsSpeechRate.coerce(rate)
        onSettingsChanged()
    }

    override fun setPitch(pitch: Float) {
        this.pitch = pitch
        onSettingsChanged()
    }

    /** Android's rule: a running session starts its sentence again; a paused one on the next play. */
    private fun onSettingsChanged() {
        if (listening !== this) return
        sendVoice()
        val at = index
        if (at < 0) return
        if (isSessionRunning) {
            if (active?.action == TtsPlaybackAction.SETTINGS_CHANGE) cancelActive()
            // Another start is still waiting for its first sound: it is finished by this one's.
            if (active != null) {
                startNeuralWhenReady()
                playAt(at)
            } else {
                request(TtsPlaybackAction.SETTINGS_CHANGE) {
                    startNeuralWhenReady()
                    playAt(at)
                    null
                }
            }
        } else {
            restartIndex = at
        }
    }

    override fun isMeteredConnection(): Boolean = jsMeteredConnection()

    override suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean {
        val voicePackage = voiceId.neuralVoicePackage() ?: return false
        val voice = neuralVoice(voicePackage) ?: return false
        val result = voice.download(onProgress)
        preparation.value = when (result) {
            WebVoiceDownload.DONE -> TtsVoicePreparationState.Idle
            // The card's not-enough-space line, with the pack's size.
            WebVoiceDownload.NO_SPACE -> TtsVoicePreparationState.Failed(voicePackage, neededFreeBytes = voice.sizeBytes())
            WebVoiceDownload.FAILED -> TtsVoicePreparationState.Failed(voicePackage)
        }
        // A pack that just arrived (terms accepted on the way) may be the chosen voice: load it now, not on Play.
        if (result == WebVoiceDownload.DONE) preloadNaturalVoice()
        return result == WebVoiceDownload.DONE
    }

    override suspend fun deleteNeuralVoicePackage(voicePackage: NeuralVoicePackage): Boolean {
        val voice = neuralVoice(voicePackage) ?: return false
        // A sentence waiting for it is read by the browser voice; a load on its way is dropped. The other voice reads on.
        if (neuralVoice(voiceId) === voice || neural === voice) {
            neuralLoadJob?.cancel()
            preloadJob?.cancel()
            startNeural(null)
        }
        jsMark("${voice.name} removed, ${voice.remove()} bytes freed")
        return !voice.isDownloaded()
    }

    override suspend fun enableSentencePlayback(): Boolean {
        if (!jsHasSpeech()) return false
        isEnabled = true
        preloadNaturalVoice()
        if (isReadingThisBook()) {
            // The player can be reading a different chapter from the newly mounted page.
            // Build the page's marks without changing the sentences indexed by the engine.
            bookController.getChapterSentences()
            bookController.enableSentenceTapDetection()
            return true
        }
        return loadChapterSentences()
    }

    override fun disableSentencePlayback() {
        isEnabled = false
        handOverFrom = null
        handingOver.value = false
        preparedLookup?.result?.cancel()
        preparedLookup = null
        preloadJob?.cancel()
        cancelActive()
        sentences = emptyList()
        sentencesHref = null
        stopEngine()
    }

    override fun playFromSentence(fragmentId: String, chapterHref: String?, onAccepted: (String) -> Unit) {
        if (!isEnabled || fragmentId.isBlank()) return
        // Lit at once, while the voice loads; a second tap before sound moves the light and the start there.
        val tapHref = chapterHref ?: lastLocator?.href
        val lit = heldSentenceLocator()
        tappedLocator(tapHref ?: return, fragmentId)?.let { target ->
            if (tapHref.substringBefore('#') == lastLocator?.href?.substringBefore('#')) {
                scope.launch { tappedHighlight.tapped(target, lit) }
            }
        }
        if (active != null) cancelActive(replaced = true)
        request(TtsPlaybackAction.SENTENCE_TAP, onAccepted) {
            val href = chapterHref ?: lastLocator?.href
            if (!awaitChapter(href)) return@request TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
            if (sentencesHref != href) {
                sentences = emptyList()
                sentencesHref = null
            }
            if (sentences.isEmpty() && !loadChapterSentences(href)) {
                return@request TtsPlaybackFailureReason.CONTENT_UNAVAILABLE
            }
            val at = sentences.indexOfFirst { it.elementId == fragmentId }
            if (at < 0) return@request TtsPlaybackFailureReason.CONTENT_UNAVAILABLE
            // Sentences were not loaded at the tap: the light narrows to the part the voice reads now, still before any audio.
            if (href != null) tappedLocator(href, fragmentId)?.let { tappedHighlight.refined(it) }
            startPlayback(at)
        }
    }

    override fun playFromChapterStart(chapterHref: String) {
        if (!isEnabled) return
        request(TtsPlaybackAction.CHAPTER) { startChapter(chapterHref) }
    }

    /** The hand-over. With the page moved away from the voice, the chapter is read from the book and the page stays (RA-57). */
    override fun continueToChapter(chapterHref: String) {
        if (!isEnabled) return
        request(TtsPlaybackAction.CHAPTER) {
            if (readerCount == 0) return@request startOffPage(chapterHref)
            val chapter = if (follower.isFollowing.value) null else offPageChapter(chapterHref.substringBefore('#'))
            // No text read that way, or back to the voice meanwhile: the page goes, as before.
            if (chapter == null || follower.isFollowing.value) return@request startChapter(chapterHref)
            startOffPage(chapter)
        }
    }

    override fun captureChapterContinuation(): (String) -> Unit {
        val source = handOverFrom
        return { href -> if (readerCount > 0 && source == handOverFrom) continueToChapter(href) }
    }

    private fun nextChapter(href: String): String? =
        readingOrder.indexOf(href).takeIf { it >= 0 }?.let { readingOrder.getOrNull(it + 1) }

    private fun cancelChapterStart() {
        cancelActive()
        // playAt can have queued speech or audio before the browser reports its start.
        if (isSessionRunning) stopEngine(keepTransport = true)
    }

    private fun continueWithoutPage(from: String) {
        val next = nextChapter(from) ?: return chapterHandOverEnded()
        if (takeListeningChapterSleep?.invoke() == true || closedSleepTimer?.atChapterEnd == true) {
            closedSleepTimer = null
            pausedAtChapterEnd(next)
            return
        }
        request(TtsPlaybackAction.CHAPTER) { startOffPage(next) }
    }

    override fun chapterHandOverEnded() {
        handOverFrom = null
        handingOver.value = false
        if (sentence.value == null) releasePlayback()
    }

    private suspend fun startOffPage(href: String): TtsPlaybackFailureReason? {
        val chapter = offPageChapter(href.substringBefore('#')) ?: return TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
        return startOffPage(chapter)
    }

    private suspend fun startOffPage(chapter: Pair<String, List<TtsSentence>>): TtsPlaybackFailureReason? {
        startingOffPage = chapter
        sentences = chapter.second
        sentencesHref = chapter.first
        return try {
            startLoaded(0)
        } finally {
            if (startingOffPage === chapter) startingOffPage = null
        }
    }

    /** The first file from [fileHref] on that has text, read off the page; files with none are walked past (RA-29). */
    private suspend fun offPageChapter(fileHref: String): Pair<String, List<TtsSentence>>? {
        val readingOrder = bookController.readingOrderHrefs()
        val at = readingOrder.indexOf(fileHref)
        for (href in if (at < 0) listOf(fileHref) else readingOrder.drop(at)) {
            val chapter = offPageSentences(href) ?: return null
            if (chapter.isNotEmpty()) return href to chapter
        }
        return null
    }

    override suspend fun chapterSentenceTexts(chapterHref: String): List<String>? {
        val source = suspendCancellableCoroutine { continuation ->
            jsChapterSource(chapterHref) { text -> if (continuation.isActive) continuation.resume(text) }
        }
        return source.takeIf { it.isNotEmpty() }
            ?.let { runCatching { headlessChapterSentenceTexts(it) }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }
    }

    private suspend fun offPageSentences(fileHref: String): List<TtsSentence>? {
        val source = suspendCancellableCoroutine { continuation ->
            jsChapterSource(fileHref) { text -> if (continuation.isActive) continuation.resume(text) }
        }
        return source.takeIf { it.isNotEmpty() }?.let { runCatching { headlessChapterSentences(it) }.getOrNull() }
    }

    private suspend fun startChapter(chapterHref: String): TtsPlaybackFailureReason? {
        if (!awaitChapter(chapterHref)) return TtsPlaybackFailureReason.CHAPTER_UNAVAILABLE
        val fileHref = chapterHref.substringBefore('#')
        if (sentencesHref != fileHref) {
            sentences = emptyList()
            sentencesHref = null
        }
        if (sentences.isEmpty() && !loadChapterSentences(fileHref)) return startPlayback(0)
        val start = chapterJumpStartIndex(
            chapterHref = chapterHref,
            sentences = sentences,
            firstSentenceFrom = { anchor -> bookController.firstSentenceFromAnchor(anchor) },
            fallback = { resolveStartIndex(useKept = false) }, // a chapter start is deliberate: playAt lets the kept place go
        )
        return startPlayback(start)
    }

    override fun togglePlayback() {
        if (!jsHasSpeech()) return
        // A start still waiting (prepared audio, the chapter) is paused too: it never sounds.
        if (isSessionRunning || active != null) {
            pause()
            return
        }
        // During a preview reading only waits for its end (resume()): a start attempt would run out of time
        // meanwhile, stop the engine and lose the sentence held.
        if (preview.value != TtsPreviewState.IDLE) {
            if (sentence.value != null) return resume()
            resumeAfterPreview = true // nothing held yet: reading starts when the preview ends, not over it
            return
        }
        val isResuming = sentence.value != null
        request(if (isResuming) TtsPlaybackAction.RESUME else TtsPlaybackAction.CONTROLS) {
            when {
                restartHeldSentenceWithNewSettings() -> null
                isResuming -> resumeFromPause().let { null }
                else -> startFromPausedPlace()
            }
        }
    }

    override fun pause() {
        val pendingChapter = handOverFrom?.let(::nextChapter)
        if (pendingChapter != null) {
            cancelChapterStart()
            pausedAtChapterEnd(pendingChapter)
            return
        }
        if (active != null) {
            handingOver.value = false
            cancelActive()
        }
        if (!isSessionRunning) return
        isSessionRunning = false
        if (listening === this) jsPause()
        releaseHeld(heldStarts.release()) // a Pause ends the hold: the page stores the audio, Play plays it
    }

    override fun resume() {
        if (index < 0 || listening !== this) return
        // A preview is loading or speaking (a media key, the sleep timer): reading waits for its end,
        // or the reading model's load would close the preview's.
        if (preview.value != TtsPreviewState.IDLE) {
            resumeAfterPreview = true
            return
        }
        if (restartHeldSentenceWithNewSettings()) return
        isSessionRunning = true
        reloadNeuralAfterPreview()
        jsResume()
    }

    private fun restartHeldSentenceWithNewSettings(): Boolean {
        val restartAt = restartIndex?.takeIf { it == index }
        restartIndex = null
        if (restartAt == null) return false
        startNeuralWhenReady()
        playAt(restartAt)
        return true
    }

    /** A preview of the other model let this one go: it loads again once that preview is over (here or in previewEnded), the browser voice reads meanwhile. */
    private fun reloadNeuralAfterPreview() {
        if (preview.value == TtsPreviewState.IDLE && neural == null && neuralVoice(voiceId) != null) startNeuralWhenReady()
    }

    override fun stop() {
        pausedStart.clear() // a stop holds nothing: Play reads the page shown (QA-BUG-0724)
        _playWentBack.value = null // and the notice about that reading goes
        chapterEndNext = null
        jumpLanding = false
        handOverFrom = null
        handingOver.value = false
        resumeAfterPreview = false // a preview still going must not start reading again after a Stop
        keptPlace.stopped()
        cancelActive()
        stopEngine()
    }

    override fun skipToNextSentence() {
        if (index < 0) return
        isSessionRunning = true
        // During a preview the preview's audio cuts this sentence: reading plays on after it, in its own voice.
        if (preview.value != TtsPreviewState.IDLE) resumeAfterPreview = true
        reloadNeuralAfterPreview()
        jsNext()
    }

    override fun skipToPreviousSentence() {
        if (index <= 0) return
        isSessionRunning = true
        // During a preview the preview's audio cuts this sentence: reading plays on after it, in its own voice.
        if (preview.value != TtsPreviewState.IDLE) resumeAfterPreview = true
        reloadNeuralAfterPreview()
        jsPrevious()
    }

    /** Starts here, or in the next chapter that has text (TTS-F14), as Android does. */
    private suspend fun startPlayback(sentenceIndex: Int? = null): TtsPlaybackFailureReason? {
        val readingOrder = bookController.readingOrderHrefs()
        return startAtFirstChapterWithText(
            maxChapterMoves = readingOrder.size,
            // The page's chapter, as Android (RA-57 round 1).
            hasSentencesHere = { loadedSentencesArePages(sentences, sentencesHref, lastLocator?.href) || loadChapterSentences() },
            startHere = { startLoaded(sentenceIndex) },
            goToNextChapter = {
                val at = readingOrder.indexOf(lastLocator?.href)
                val next = if (at < 0) null else readingOrder.getOrNull(at + 1)
                next != null && awaitChapter(next)
            },
            // A plain Play (no index) that walked past an empty chapter is not a deliberate start: it may still use the kept place (as Android).
            startAtChapterStart = { startLoaded(if (sentenceIndex == null) null else 0) },
        )
    }

    private suspend fun startLoaded(sentenceIndex: Int?): TtsPlaybackFailureReason? {
        if (readingOrder.isEmpty()) readingOrder = bookController.readingOrderHrefs()
        val settings = getReaderSettingsUseCase().first()
        voiceId = forThisBook(settings.ttsVoiceId)
        rate = TtsSpeechRate.coerce(settings.ttsRate)
        pitch = settings.ttsPitch
        // A chapter a phone prepared plays from that audio; its download is waited for, as on iPhone.
        val chapter = sentences
        val chapterHref = sentencesHref
        // The lookup begun when the chapter's sentences were loaded, if it is this chapter and not stale; else a fresh one.
        val taken = preparedLookup
        preparedLookup = null
        // Chapter and age decide before waiting: a too-old or other-chapter lookup, even a pending one, is cancelled and Play asks afresh.
        val ahead = taken?.takeIf { mayReusePreparedLookup(it.href == chapterHref && it.sentences == chapter, nowMillis() - it.startedAt, PREFETCH_FRESH_MS, "", "") }
        if (taken != null && ahead == null) taken.result.cancel()
        val prepared = chapterHref?.let { href ->
            withTimeoutOrNull(PREPARED_WAIT_MS) {
                val early = ahead?.result?.await()
                // Reused only under the account state Play sees now (a sign-in or profile change since makes it ask again).
                if (ahead != null && early != null && mayReusePreparedLookup(true, nowMillis() - ahead.startedAt, PREFETCH_FRESH_MS, early.first, preparedAudio.accountState())) {
                    early.second
                } else {
                    preparedAudio.lookup(bookUuid, serverId, href, SpokenTexts.forChapter(bookUuid, chapter)).second
                }
            }
        }
        // The page moved to another chapter meanwhile (its sentences were dropped): this start is
        // given up, so an index meant for the old chapter never plays in the new one. The same
        // chapter loaded again (a new list, same sentences) still plays.
        if (sentencesHref == null || sentencesHref != chapterHref || sentences != chapter) {
            jsMark("start given up: the chapter changed")
            cancelActive()
            chapterHandOverEnded()
            return null
        }
        forgetListenWork()
        jsSentences(buildJsonArray { sentences.forEach { add(JsonPrimitive(SpokenTexts.spoken(bookUuid, it.text))) } }.toString())
        preparedDurations = prepared?.durationsMs.orEmpty()
        preparedAt = prepared?.urls?.map { it != null }.orEmpty()
        preparedRate = prepared?.madeAtRate ?: 1f
        preparedVoice.value = prepared?.let { it.voiceId ?: SYSTEM_VOICE_ID }
        if (prepared != null) {
            jsPrepared(buildJsonArray { prepared.urls.forEach { add(JsonPrimitive(it)) } }.toString())
            jsMark("prepared ${prepared.urls.count { it != null }} of ${prepared.urls.size}")
        }
        // Then the downloaded voice, if chosen and kept; else the browser's voice.
        startNeuralWhenReady()
        narratedHref = sentencesHref
        count.value = sentences.size
        val startAt = sentenceIndex ?: resolveStartIndex() // takes the kept place; it is let go when the engine's "start" event arrives (QA-BUG-1194 round 6)
        keptPlace.armStart()
        playAt(startAt)
        return null
    }

    /** Android's rule: the first sentence that starts on the page showing. */
    private suspend fun resolveStartIndex(useKept: Boolean = true): Int {
        val kept = if (useKept) keptPlace.take(resumePlaceRead.await()) else null
        resumeIndexFromPlace(
            kept, sentencesHref, sentences,
            firstVisibleElementId = { bookController.getVisibleSentenceId() },
            fromEarlierProcess = kept.isFromEarlierProcess(),
            isOnPage = ::isOnPage,
        )?.let { index -> return index }
        val visibleId = bookController.getVisibleSentenceId() ?: return 0
        return sentences.indexOfFirst { it.elementId == visibleId }.coerceAtLeast(0)
    }

    private suspend fun isOnPage(elementId: String): Boolean =
        bookController.checkSentenceVisibility(elementId).visibleFraction > 0.0

    override fun followVoice() {
        if (readerCount == 0) return
        returningToVoice?.cancel()
        returningToVoice = scope.launch {
            val href = narratedHref ?: return@launch
            if (!isReadingThisBook() || sentence.value?.elementId == null) return@launch
            if (!awaitChapter(href)) return@launch
            if (sentencesHref != href) loadChapterSentences(href)
            val held = sentence.value?.takeIf { it.elementId != null } ?: return@launch
            if (!isReadingThisBook() || narratedHref != href) return@launch
            val controller = bookController as? IosBookController
            controller?.spokenText = held.text
            try {
                follower.backToVoice()
            } finally {
                controller?.spokenText = null
            }
        }
    }

    private suspend fun awaitChapter(chapterHref: String?): Boolean {
        if (chapterHref == null) return true
        // A contents entry can carry an anchor; the locator only ever names the file.
        val fileHref = chapterHref.substringBefore('#')
        // shortcut: asked again every second. The web page undoes a move made while its size is
        // changing (reader-glue's hold after a resize), and pressing Play changes the size by
        // showing the listening card. Fix that hold and this loop can be one call again.
        return withTimeoutOrNull(CHAPTER_READY_TIMEOUT_MS) {
            while (lastLocator?.href != fileHref) {
                bookController.goToChapter(chapterHref)
                withTimeoutOrNull(CHAPTER_ASK_AGAIN_MS) { readyHref.first { it == fileHref } }
            }
            readyHref.first { it == fileHref }
            true
        } ?: false
    }

    private suspend fun loadChapterSentences(expectedHref: String? = lastLocator?.href): Boolean {
        val href = expectedHref
            ?: withTimeoutOrNull(CHAPTER_READY_TIMEOUT_MS) { readyHref.first { it != null } }
            ?: return false
        if (lastLocator?.href != href) return false
        val loaded = bookController.getChapterSentences()
        if (loaded.isEmpty() || lastLocator?.href != href) return false
        sentences = loaded
        sentencesHref = href
        if (isEnabled) {
            bookController.enableSentenceTapDetection()
            prefetchPrepared(href, loaded)
        }
        return true
    }

    // ---- A voice's sample in the Voices sheet ----

    private var resumeAfterPreview = false
    private var previewRound = 0 // a replaced preview's late events are dropped

    override fun previewVoice(voiceId: String?, text: String) {
        if (text.isBlank() || !jsHasSpeech()) return
        resumeAfterPreview = resumeAfterPreview || isSessionRunning
        pause()
        val round = ++previewRound
        if (preview.value != TtsPreviewState.IDLE) jsStopOnce() // the one it replaces stops now
        preview.value = TtsPreviewState.LOADING
        val onEvent: (String) -> Unit = { event ->
            if (round != previewRound) Unit
            else if (event == "start") preview.value = TtsPreviewState.SPEAKING else previewEnded()
        }
        previewJob?.cancel() // a neural preview still loading must not play over this one
        val voice = neuralVoice(voiceId) ?: return jsSpeakOnce(text, voiceId, rate.exact(), pitch.exact(), onEvent)
        // Its load closes the reading model: reading lets go of it now (a first load still running
        // included, or it would close the preview's model after), and resume() loads it again.
        if (neural !== voice) {
            neuralLoadJob?.cancel()
            startNeural(null)
        }
        previewJob = scope.launch {
            val url = if (voice.isDownloaded() && voice.load()) voice.synthesize(text, voiceId, rate, epubPublication.language) else null
            if (preview.value != TtsPreviewState.LOADING) {
                url?.let(::revokeWebAudioUrl)
                return@launch
            }
            if (url == null) return@launch onEvent("error")
            jsPlayOnce(url) { event ->
                if (event != "start") revokeWebAudioUrl(url)
                onEvent(event)
            }
        }
    }

    private var previewJob: Job? = null

    override fun stopPreview() {
        if (preview.value == TtsPreviewState.IDLE) return
        previewJob?.cancel()
        jsStopOnce()
        previewEnded()
    }

    /**
     * Reading plays on if it was; reading that went on meanwhile (a skip) gets its own voice back, which
     * the preview's load had closed; with the browser voice chosen the preview's model goes.
     */
    private fun previewEnded() {
        preview.value = TtsPreviewState.IDLE
        val steps = afterPreview(
            resumeWanted = resumeAfterPreview,
            isReading = isSessionRunning,
            readingVoiceIsNeural = neuralVoice(voiceId) != null,
            readingVoiceOn = neural != null,
        )
        // Launched before any later preview's load, so the lock runs it first.
        if (steps.closeModel) scope.launch { closeWebNeuralModel() }
        if (steps.reloadReadingVoice) startNeuralWhenReady()
        if (!steps.resume) return
        resumeAfterPreview = false
        if (sentence.value != null) {
            request(TtsPlaybackAction.PREVIEW_RESUME) { resume().let { null } }
        } else if (isEnabled) {
            request(TtsPlaybackAction.PREVIEW_RESUME) { startPlayback() }
        }
    }

    // ---- One word (the shared coordinator pauses narration, speaks, resumes) ----

    private class WebWordClip(val text: String, val voiceId: String, val rate: Float) : WordAudioClip

    private val wordCoordinator = SpeakWordCoordinator(
        scope = scope,
        audioSource = object : WordAudioSource {
            override suspend fun synthesize(text: String, voiceId: String, rate: Float): WordAudioClip =
                WebWordClip(text, voiceId, rate)
        },
        player = object : WordPlayer {
            override suspend fun play(clip: WordAudioClip, speed: Float) {
                clip as WebWordClip
                suspendCancellableCoroutine { continuation ->
                    jsSpeakOnce(clip.text, clip.voiceId, clip.rate.exact(), 1.0) { event ->
                        if (event != "start" && continuation.isActive) continuation.resume(Unit)
                    }
                }
            }

            override fun stop() {
                if (listening === this@WebTtsController) jsStopOnce()
            }
        },
        interruptions = listOf(
            object : WordAudioInterruption {
                override fun isPlayingNow(): Boolean = isSessionRunning
                override fun pause() = this@WebTtsController.pause()
                override fun resume() = this@WebTtsController.resume()
            },
        ),
    )

    override val wordState: Flow<SpeakWordState> = wordCoordinator.state
    override val wordFailures: Flow<SpeakWordFailure> = wordCoordinator.failures

    private suspend fun wordVoice(language: String): WordVoiceResolution {
        if (!jsHasSpeech()) return WordVoiceResolution.Hidden
        if (voices.isEmpty()) availableVoices()
        return resolveWordVoice(
            selectedVoiceId = getReaderSettingsUseCase().first().ttsVoiceId,
            voices = voices,
            defaultSystemVoiceId = defaultVoiceId,
            hasAcceptedSupertonicTerms = false,
            preparingPackage = null,
            language = language,
        )
    }

    override suspend fun canSpeakWord(language: String): Boolean = wordVoice(language) is WordVoiceResolution.Usable

    override fun speakWord(word: String, language: String) {
        if (isSpeakableWordForm(word)) speakText(prepareWordForSpeech(word), language)
    }

    override fun speakText(text: String, language: String) {
        scope.launch {
            if (text.isBlank()) return@launch
            val voice = wordVoice(language) as? WordVoiceResolution.Usable ?: return@launch
            wordCoordinator.speak(
                ResolvedWord(
                    text = text,
                    voiceId = voice.voiceId,
                    voiceName = voice.name,
                    isNeural = false,
                    rate = minOf(rate, MAX_WORD_RATE),
                ),
            )
        }
    }

    override fun stopWord() = wordCoordinator.stop()

    private fun cancelPublicationWork() {
        reopenLanding?.cancel()
        wordCoordinator.stop()
        previewRound++
        previewJob?.cancel()
        preloadJob?.cancel()
        neuralLoadJob?.cancel()
        neuralJob?.cancel()
        jsStopOnce()
    }

    override fun close() {
        releasePlayback()
        placeSaver.flush()
        wordCoordinator.close()
        neuralJob?.cancel()
        neuralUrls.values.flatten().forEach(::revokeWebAudioUrl)
        // The browser has one voice for the whole page: leave it alone if a newer reader has it.
        if (listening === this) {
            listening = null
            jsStopOnce()
            jsStop()
            jsListen(null)
            jsListenForNativeScroll(null)
        }
        scope.cancel()
    }

    companion object {
        // The bridge has one open publication. Let the old reader's scope go while its
        // callbacks still belong to that publication, before the next reader installs them.
        internal fun stopForPublicationChange() {
            val previous = listening ?: return
            previous.cancelPublicationWork()
            previous.stop()
            if (listening === previous) {
                listening = null
                jsListen(null)
                jsListenForNativeScroll(null)
            }
        }

        /** The reader whose controller the engine reports to. */
        private var listening: WebTtsController? = null

        private const val START_TIMEOUT_MS = 30_000L
        // As iPhone's fetchBeforePlaying.
        private const val PREPARED_WAIT_MS = 60_000L
        /** A lookup begun ahead of Play is used for this long; after it Play asks again (a chapter may have been prepared meanwhile). */
        private const val PREFETCH_FRESH_MS = 120_000L
        // How a prepared chapter names the phone's own system voice (ReaderOverlay's label).
        private const val SYSTEM_VOICE_ID = "__system_voice__"
        private const val CHAPTER_READY_TIMEOUT_MS = 5_000L
        private const val CHAPTER_ASK_AGAIN_MS = 1_000L
        private const val MAX_WORD_RATE = 1f
        private const val HOLD_SLICE_MS = 100L
        /** Sentences the voice makes past the one playing, so the next is ready when it ends. */
        private const val KOKORO_AHEAD = 2
        /** Sentences behind the one playing whose voice audio is kept, for a skip back (about 1 MB each). */
        private const val KOKORO_BEHIND = 3

        /** About 16 characters a second at normal speed. */
        private const val MS_PER_CHARACTER = 60f
    }
}
