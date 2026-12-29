package com.retro99.reader.ui.tts

import okio.Path
import okio.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield

/**
 * A player that records what the engine asked of it and reports callbacks only when the
 * test says so, the way a real player does: ExoPlayer delivers its callbacks on the
 * application looper, after the call that caused them has returned.
 */
internal class FakeTtsEnginePlayer : TtsEnginePlayer {
    /** The last volume the engine set (the sleep timer's fade). */
    var volume: Float = 1f
        private set
    override fun setVolume(volume: Float) { this.volume = volume }


    private val listeners = mutableListOf<TtsEnginePlayerListener>()

    /** Every command the engine sent, in order. */
    val commands = mutableListOf<String>()

    var items: List<TtsEnginePlayerItem> = emptyList()
        private set

    /** Index into [items] of the item the player is on. */
    var itemPosition: Int = 0
        private set

    var reportedDurationMs: Long = 1_000L

    var pitch: Float = 1f
        private set

    var speed: Float = 1f
        private set

    var seekedToMs: Long? = null
        private set

    var isReleased: Boolean = false
        private set

    /**
     * The queue ran out and the player is in ExoPlayer's `STATE_ENDED`. An item appended
     * afterwards does not undo it, and a [play] is answered with nothing at all — the
     * state the phone sat in at 20:36:13 on 2026-10-09.
     */
    var isAtEndOfQueue: Boolean = false
        private set

    /**
     * When true the player answers the engine's commands the way a real one does: a [play]
     * reports the item it moved to, readiness and `isPlaying`, a [pause] reports
     * `isPlaying=false`. Off by default, so tests written before this flag keep driving
     * every callback themselves.
     */
    var reportsPlaybackItself: Boolean = false

    /** Every item the engine ever queued, in order, across playlists. */
    val queuedItems = mutableListOf<TtsEnginePlayerItem>()

    override val durationMs: Long
        get() = reportedDurationMs

    override val currentMediaId: String?
        get() = items.getOrNull(itemPosition)?.mediaId

    override val itemCount: Int
        get() = items.size

    override fun hasNextItem(): Boolean = itemPosition < items.lastIndex

    /** How many listeners are attached, so a test can see the engine let the player go. */
    val listenerCount: Int
        get() = listeners.size

    override fun addListener(listener: TtsEnginePlayerListener) {
        if (listeners.none { it === listener }) listeners += listener
    }

    override fun removeListener(listener: TtsEnginePlayerListener) {
        listeners.removeAll { it === listener }
    }

    override fun setPlaybackParameters(speed: Float, pitch: Float) {
        this.speed = speed
        this.pitch = pitch
        commands += "parameters:$speed:$pitch"
    }

    override fun setItems(items: List<TtsEnginePlayerItem>) {
        this.items = items.toList()
        itemPosition = 0
        isAtEndOfQueue = false
        queuedItems += items
        commands += "setItems:${items.joinToString(",") { it.mediaId }}"
    }

    override fun addItem(item: TtsEnginePlayerItem) {
        items = items + item
        queuedItems += item
        commands += "addItem:${item.mediaId}"
    }

    override fun clearItems() {
        items = emptyList()
        itemPosition = 0
        isAtEndOfQueue = false
        commands += "clearItems"
    }

    override fun prepare() {
        commands += "prepare"
    }

    override fun play() {
        if (isGone) {
            commands += "play-on-gone-player"
            return
        }
        commands += "play"
        if (!reportsPlaybackItself) return
        // A player whose queue has run out answers a play with nothing: STATE_ENDED is
        // only left by a seek or a new playlist.
        if (isAtEndOfQueue || items.isEmpty()) {
            commands += "play-ignored-ended"
            return
        }
        reportPlaylistItem()
        reportReady()
        reportPlaying(true)
    }

    override fun pause() {
        if (isGone) {
            commands += "pause-on-gone-player"
            return
        }
        commands += "pause"
        if (reportsPlaybackItself) reportPlaying(false)
    }

    override fun stop() {
        isAtEndOfQueue = false
        commands += "stop"
    }

    override fun seekTo(positionMs: Long) {
        seekedToMs = positionMs
        commands += "seekTo:$positionMs"
    }

    override fun release() {
        isReleased = true
        commands += "release"
    }

    // ---- what the real player reports back, driven by the test ----

    /** The player announced the item it is on, as ExoPlayer does for a new playlist. */
    fun reportPlaylistItem() {
        forEach { it.onItemTransition(currentMediaId, isAutoAdvance = false) }
    }

    fun reportReady() {
        forEach { it.onReady() }
    }

    fun reportPlaying(isPlaying: Boolean) {
        forEach { it.onIsPlayingChanged(isPlaying) }
    }

    fun reportOutsidePause() {
        forEach { it.onPlayWhenReadyChanged(false) }
        reportPlaying(false)
    }

    fun reportOutsideResume() {
        forEach { it.onPlayWhenReadyChanged(true) }
        reportPlaying(true)
    }

    fun reportSeeked(positionMs: Long) {
        forEach { it.onSeeked(positionMs) }
    }

    fun reportError(error: Throwable) {
        forEach { it.onError(error) }
    }

    /** The item the player is on played out: on to the next queued one, or the end. */
    fun finishCurrentItem() {
        if (hasNextItem()) {
            itemPosition++
            forEach { it.onItemTransition(currentMediaId, isAutoAdvance = true) }
        } else {
            reportEnded()
        }
    }

    /**
     * The audio that was playing ran out and the end-of-queue callback arrives — even if
     * an item was appended behind the player in the meantime, which is the ordering the
     * phone logged at 20:36:13 (an appended clip 5 ms before `state=ENDED`).
     */
    fun reportEnded() {
        isAtEndOfQueue = true
        forEach { it.onEnded() }
        if (reportsPlaybackItself) reportPlaying(false)
    }

    /**
     * The player was taken away under the engine: the media service was destroyed, or it
     * was released from outside. Afterwards it answers commands with nothing, the way a
     * released ExoPlayer does — it only logs "sending message to a Handler on a dead
     * thread" — and it reports no callback of its own.
     */
    fun reportPlayerGone() {
        forEach { it.onPlayerGone() }
        isGone = true
    }

    /** True once [reportPlayerGone] was called: every later command is a no-op. */
    var isGone: Boolean = false
        private set

    /** The player moved to something that is not read-aloud audio. */
    fun reportExternalItem() {
        forEach { it.onItemTransition("audiobook:1", isAutoAdvance = false) }
    }

    private fun forEach(block: (TtsEnginePlayerListener) -> Unit) {
        listeners.toList().forEach(block)
    }
}

internal class FakeTtsEnginePlayerProvider(
    player: FakeTtsEnginePlayer,
) : TtsEnginePlayerProvider {

    /**
     * The player the next acquisition hands out. A test whose player goes away swaps in a
     * fresh one, as the production provider does when the service is started again.
     */
    var player: FakeTtsEnginePlayer = player

    var localPlayersCreated: Int = 0
        private set

    var notificationPlayersAcquired: Int = 0
        private set

    override suspend fun notificationPlayer(): TtsEnginePlayer {
        notificationPlayersAcquired++
        return player
    }

    override fun createLocalPlayer(): TtsEnginePlayer {
        localPlayersCreated++
        return player
    }
}

/**
 * Synthesis the test controls: a sentence's text decides whether it succeeds, returns an
 * error result or throws. Always suspends once, as real synthesis does.
 */
internal class FakeSentenceAudioSource(private val directory: Path) : TtsSentenceAudioSource {

    /** When set, looking up the chapter's prepared audio waits on it, so a start stays under way. */
    var preparedLookupGate: CompletableDeferred<Unit>? = null

    /** Called with the book language of every prepared chapter lookup (RA-62). */
    var onPreparedChapterLookup: (String?) -> Unit = {}

    override suspend fun preparedChapterForPlayback(
        bookId: String,
        serverId: String?,
        chapterHref: String,
        texts: List<String>,
        language: String?,
    ): TtsPreparedChapterPlayback? {
        onPreparedChapterLookup(language)
        preparedLookupGate?.await()
        return null
    }

    /** Files are real PCM WAVs, so pieces can be joined. */
    var realWav = false
    val storedFiles = mutableListOf<Path>()
    val pinnedFiles = mutableListOf<Path>()
    val unpinnedFiles = mutableListOf<Path>()
    override fun fileStored(file: Path) { storedFiles += file }
    override fun pinFile(file: Path) { pinnedFiles += file }
    override fun unpinFile(file: Path) { unpinnedFiles += file }

    /** The error a failing text reports instead of "no audio" (the speech server's failure name). */
    val failureErrors = mutableMapOf<String, String>()

    /** Texts whose synthesis returns [TtsSynthesisStatus.ERROR]. */
    val failingTexts = mutableSetOf<String>()

    /** Texts whose synthesis throws. */
    val throwingTexts = mutableSetOf<String>()

    /** Texts whose synthesis reports cancellation. */
    val cancelledTexts = mutableSetOf<String>()

    /** Texts whose synthesis never completes, as a wedged engine never does. */
    val neverCompletingTexts = mutableSetOf<String>()

    /**
     * Texts whose synthesis waits for [completeSynthesis], so a test can sit inside the
     * gap a slow voice leaves between sentences: the clip that is playing has ended and
     * the next one is still being made.
     */
    val deferredTexts = mutableSetOf<String>()

    /** Texts answered from the cache: instantly, flagged [TtsSynthesisResult.cached]. */
    val cachedTexts = mutableSetOf<String>()

    override suspend fun isCached(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?, preparedPitch: Float): Boolean = text in cachedTexts

    val requestedTexts = mutableListOf<String>()

    /** Every request with the settings it was made with, in order. */
    val requests = mutableListOf<SynthesisRequest>()

    var durationMs: Long? = 1_000L

    /** A slow voice: each synthesis takes this many seconds of (virtual) time per second of its speech. */
    var workPerSpeech: Double = 0.0

    /** The first piece of a real voice is made slower than the rest (model warm-up). */
    var firstPieceWorkFactor: Double = 1.0
    private var workedPieces = 0

    /** Lengths for single texts, over [durationMs]. */
    val durationsByText = mutableMapOf<String, Long>()

    /** Texts whose result carries no duration (a file whose header cannot be read): QA-BUG-3029. */
    val nullDurationTexts = mutableSetOf<String>()

    /** How many prepared keys were computed: the chapter's keys hash every sentence (C2). */
    var preparedKeyCalls = 0

    val preparedModelVersions = mutableListOf<String?>()

    override fun preparedKeyOrNull(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): String {
        preparedKeyCalls++
        return "$text|$voiceId|$rate|$pitch" + (language?.let { "|$it" } ?: "")
    }

    override fun preparedKeyForPlayback(text: String, voiceId: String?, modelVersion: String?, rate: Float, pitch: Float, language: String?): String {
        preparedModelVersions += modelVersion
        return preparedKeyOrNull(text, voiceId, rate, pitch, language)
    }

    data class SynthesisRequest(
        val text: String,
        val voiceId: String?,
        val rate: Float,
        val pitch: Float,
        val language: String? = null,
    )

    /** One gate per text: once opened, every later synthesis of that text runs through. */
    private val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val awaitedTexts = mutableSetOf<String>()

    /** Lets the synthesis of [text] finish, whether it is waiting yet or not. */
    fun completeSynthesis(text: String) {
        gateFor(text).complete(Unit)
    }

    /** True while a synthesis of [text] is waiting for [completeSynthesis]. */
    fun isAwaitingCompletion(text: String): Boolean = text in awaitedTexts

    private fun gateFor(text: String): CompletableDeferred<Unit> =
        gates.getOrPut(text) { CompletableDeferred() }

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        language: String?,
    ): TtsSynthesisResult {
        requestedTexts += text
        requests += SynthesisRequest(text = text, voiceId = voiceId, rate = rate, pitch = pitch, language = language)
        yield()
        if (text in neverCompletingTexts) awaitCancellation()
        if (text in deferredTexts) {
            awaitedTexts += text
            try {
                gateFor(text).await()
            } finally {
                awaitedTexts -= text
            }
        }
        if (text in throwingTexts) throw IOException("synthesis failed for \"$text\"")
        if (text in failingTexts) {
            return TtsSynthesisResult(status = TtsSynthesisStatus.ERROR, error = failureErrors[text] ?: "no audio")
        }
        if (text in cancelledTexts) {
            return TtsSynthesisResult(status = TtsSynthesisStatus.CANCELLED)
        }
        if (workPerSpeech > 0.0 && text !in cachedTexts) {
            val factor = if (workedPieces++ == 0) firstPieceWorkFactor else 1.0
            delay(((durationsByText[text] ?: durationMs ?: 0L) * workPerSpeech * factor + 115L).toLong()) // 115 ms a piece, like the real voice
        }
        val file = directory / "${text.hashCode()}-$voiceId-$rate-$pitch.wav"
        if (realWav) writePcm16Wav(file, FloatArray(100) { 0.1f }, sampleRate = 1000) else file.writeBytes(ByteArray(WAV_BYTES))
        return TtsSynthesisResult(
            status = TtsSynthesisStatus.SUCCESS,
            file = file,
            durationMs = if (text in nullDurationTexts) null else durationsByText[text] ?: durationMs,
            cached = text in cachedTexts,
        )
    }

    private companion object {
        const val WAV_BYTES = 64
    }
}

internal class FakeTtsSynthesizer : TtsSynthesizer {
    var modelVersion: String? = null
    override fun activeModelVersion(voiceId: String?): String? = modelVersion

    private val voice = TtsVoice(id = "en-us", name = "Test voice", locale = "en-US")

    override fun isReady(): Boolean = true

    override suspend fun awaitReady(timeoutMs: Long): Boolean = true

    override fun availableVoices(): List<TtsVoice> = listOf(voice)

    override fun defaultVoice(): TtsVoice = voice

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = TtsSynthesisResult(status = TtsSynthesisStatus.ERROR)

    override fun stop() = Unit

    override suspend fun release() = Unit
}
