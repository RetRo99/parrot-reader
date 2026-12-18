package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.reader.ui.navigator.TtsVoiceFallback
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** The two numbers the guard reads; iPhone answers from os_proc_available_memory and task_vm_info. */
interface NeuralMemoryProbe {
    /** What the system still lets this app allocate; null when it cannot say. */
    fun availableBytes(): Long?

    /** What the system counts against the app (phys_footprint); null when unknown. */
    fun footprintBytes(): Long?
}

/** Marks a load asked for by the reader itself (see [NeuralMemoryGuard.forReader]). */
private class ReaderRequest : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ReaderRequest>
}

/**
 * Keeps a neural model (Kokoro, Supertonic) from getting the app killed for memory: asks [policy]
 * before a load, lets go of an idle model under memory pressure, and remembers for the session
 * which voice fell back to the system voice and why. Platform parts: [probe], [isReading] (a read-aloud
 * session exists: playing, starting, handing over or PAUSED, since pause is not idle), [isPreparing] (a chapter
 * preparation runs), and whoever calls [onPressure]. Logs under tag [TAG].
 *
 * Lock order: this guard's [admission] mutex is the outermost lock. Under it the guard calls a resident's `release`,
 * which takes that engine's own mutex. An engine must therefore never call [acquire], [admitLoad], [onPressure] or
 * [loadFinished] while it holds its own mutex; it asks first, then takes its lock to load or to synthesize ([measured],
 * [synthesizing]'s count and [loadFailed] take no lock and may run inside the engine's lock).
 *
 * Every use of a model goes through [acquire] under [admission], also when it is loaded: [onPressure] checks "in use" and
 * releases under the same lock, so a start either sees the model gone (and loads it again) or is counted in use first.
 */
class NeuralMemoryGuard(
    private val probe: NeuralMemoryProbe,
    private val isReading: () -> Boolean,
    private val isPreparing: () -> Boolean = { false },
    private val policy: NeuralVoiceMemoryPolicy = NeuralVoiceMemoryPolicy(),
    /** A session that plays or starts (not one paused): backgrounded, only this keeps a model ([isReading] counts paused too). */
    private val isPlaying: () -> Boolean = isReading,
) {
    /** The app is in the background: set only by [enteredBackground] (the observer, at once), cleared by [onForeground]. */
    private val backgrounded = MutableStateFlow(false)

    /** The app came back to the screen: a synthesis that ends now keeps its model. */
    fun onForeground() {
        backgrounded.value = false
        backgroundEpoch.update { it + 1 }
    }

    /** The voice the reader has chosen, as it last said ([readerChose]); null until a reader says. */
    private class Chosen(val voicePackage: NeuralVoicePackage?)

    private val chosen = MutableStateFlow<Chosen?>(null)

    /** The reader's chosen voice is now [voiceId]: notices and fallbacks are recorded for that package only. */
    fun readerChose(voiceId: String?) {
        chosen.value = Chosen(voiceId.neuralVoicePackage())
    }

    /** Whether a refusal of [voicePackage] concerns the reader (no reader has said yet: every package does). */
    private fun isChosen(voicePackage: NeuralVoicePackage): Boolean = chosen.value.let { it == null || it.voicePackage == voicePackage }

    /** The fallbacks that restart the reader in the system voice (a settings restart, which never asks memory again: [readerStart]). */
    fun restartsFor(chosenVoiceId: () -> String?): Flow<NeuralFallback> = fallbacksFor(chosenVoiceId)

    /**
     * Runs [block] as a start of the reader (every attempt) whose chosen voice is [voiceId]. A start the user asked for ([isUserStart]:
     * Play, resume, a chapter, a sentence) asks memory again after a fallback of that voice, whatever came before it. A settings restart
     * (speed, pitch, a voice change underneath, which is how a fallback restarts the reader) never does: the fallback's own restart keeps
     * the system voice, and refusal, fallback, restart cannot loop. No marker is handed from one start to another.
     */
    suspend fun <T> readerStart(voiceId: String?, isUserStart: Boolean = false, block: suspend () -> T): T {
        readerChose(voiceId)
        if (isUserStart) voiceId.neuralVoicePackage()?.let { retryAtChapterStart(it) }
        return forReader(block)
    }

    /** The read-aloud session paused or ended (lock screen, headset, a call, the sleep timer, the book's end): in the background its model goes. */
    suspend fun onSessionIdle() {
        if (backgrounded.value) applyBackgroundRule { backgrounded.value }
    }

    /** The background rule, under the lock, only while [stillApplies] holds there (the app may have come back while this waited for the lock). */
    private suspend fun applyBackgroundRule(stillApplies: () -> Boolean) = admission.withLock {
        if (stillApplies()) pressureUnderLock(NeuralVoiceMemoryPolicy.Pressure.BACKGROUNDED)
    }

    /** Bumped by every move to or from the background, so a late background handler can tell it is stale. */
    private val backgroundEpoch = MutableStateFlow(0L)

    /** The app went to the background (call at once, in the observer): returns the epoch to hand to [onBackgrounded]. */
    fun enteredBackground(): Long {
        backgrounded.value = true
        return backgroundEpoch.updateAndGet { it + 1 }
    }

    /** The background rule for the move [enteredBackground] returned [epoch] for; nothing when the app has come back since. */
    suspend fun onBackgrounded(epoch: Long) {
        if (backgroundEpoch.value != epoch) return
        applyBackgroundRule { backgroundEpoch.value == epoch && backgrounded.value }
    }

    /**
     * The other voice's preparation ended: when [chosenVoiceId] reads in the system voice only because the other voice was busy, that
     * ends now and this returns true (the reader restarts in its own voice at the sentence it is on). Still preparing: false.
     */
    fun otherVoiceFreed(chosenVoiceId: String?): Boolean {
        val voicePackage = chosenVoiceId.neuralVoicePackage() ?: return false
        if (isPreparing()) return false
        while (true) {
            val current = fellBack.value
            if (current[voicePackage] != TtsVoiceFallback.OTHER_VOICE_IN_USE) return false
            if (fellBack.compareAndSet(current, current - voicePackage)) return true
        }
    }

    /**
     * When a voice that waited for the other one may go back to its own: the other voice's preparation ([preparationRunning])
     * ended, or a model load ended with none left under way (QA-BUG-0287: a refusal while the other voice was only loading).
     */
    fun otherVoiceFreeMoments(preparationRunning: Flow<Boolean>): Flow<Unit> = merge(
        preparationRunning.distinctUntilChanged().filter { running -> !running }.map { },
        loadsEnded,
    )

    private val loadsEnded = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Whether [voiceId] reads in the system voice right now: a fallback, or the other voice is busy (not sticky; see [otherVoiceFreed]). */
    fun readsSystemVoice(voiceId: String?): Boolean = voiceId.neuralVoicePackage()?.let { it in fellBack.value } == true

    private class Resident(val isLoaded: () -> Boolean, val release: suspend () -> Unit)

    /** What [acquire] decided. */
    enum class Admission {
        /** The model is loaded: use it (ask again if it is gone by the time the engine looks). */
        LOADED,

        /** Load it now, and end with [loadFinished], [loadFailed] or [loadEnded]. */
        LOAD,

        /** Not now: a fallback (memory) or the other voice is in use; [loadRefusal] says which. */
        REFUSED,
    }

    private val admission = Mutex()
    private val residents = MutableStateFlow<Map<NeuralVoicePackage, Resident>>(emptyMap())
    private val fellBack = MutableStateFlow<Map<NeuralVoicePackage, TtsVoiceFallback>>(emptyMap())
    private val loading = MutableStateFlow<Set<NeuralVoicePackage>>(emptySet())
    private val warnedWhileLoading = MutableStateFlow<Set<NeuralVoicePackage>>(emptySet())
    private val lastRefusal = MutableStateFlow<Map<NeuralVoicePackage, TtsVoiceFallback>>(emptyMap())
    private val chapterStarts = MutableStateFlow(0)

    /** Syntheses under way per package (a sentence, a voice preview, a spoken word): the model is in use while one runs. */
    private val syntheses = MutableStateFlow<Map<NeuralVoicePackage, Int>>(emptyMap())

    /**
     * Each package's last fallback with a serial number, until it is cleared: what [fallbacksFor] reports. The serial makes a new
     * fallback a new value even when a collector missed the clear in between (a state flow keeps only the latest value).
     */
    private val lastFallback = MutableStateFlow<Map<NeuralVoicePackage, Pair<TtsVoiceFallback, Long>>>(emptyMap())
    private val fallbackSerial = MutableStateFlow(0L)

    /**
     * Why each package does not read in its own voice now: a fallback (the system voice reads), or
     * [TtsVoiceFallback.OTHER_VOICE_IN_USE] (it could not load yet; it is asked again next time, nothing sticks). The Listening sheet
     * says so for the voice it concerns.
     */
    val fallenBack: StateFlow<Map<NeuralVoicePackage, TtsVoiceFallback>> get() = fellBack

    /**
     * The fallbacks of the voice a reader chose ([chosenVoiceId]), read from the per-package state: another package's fallback never
     * hides this one, and a reader that opens later still sees it. Once per fallback; a busy refusal is none.
     */
    fun fallbacksFor(chosenVoiceId: () -> String?): Flow<NeuralFallback> = lastFallback
        .map { all ->
            chosenVoiceId().neuralVoicePackage()?.let { voicePackage ->
                all[voicePackage]?.let { (reason, serial) -> NeuralFallback(voicePackage, reason) to serial }
            }
        }
        .distinctUntilChanged()
        .filterNotNull()
        .map { (fallback, _) -> fallback }

    private fun isSynthesizing(voicePackage: NeuralVoicePackage) = (syntheses.value[voicePackage] ?: 0) > 0

    private fun isBusy(voicePackage: NeuralVoicePackage) =
        isReading() || isPreparing() || chapterStarts.value > 0 || isSynthesizing(voicePackage)

    /** A model that [isLoaded] and can be let go of with [release]. */
    fun register(voicePackage: NeuralVoicePackage, isLoaded: () -> Boolean, release: suspend () -> Unit) {
        residents.update { it + (voicePackage to Resident(isLoaded, release)) }
    }

    /** Runs [block] as the reader itself: its own previous engine may be let go of when it switches voice (not one preparing). */
    suspend fun <T> forReader(block: suspend () -> T): T = withContext(ReaderRequest()) { block() }

    /**
     * Runs [block], a synthesis in [voicePackage], with the model counted in use: a memory warning keeps it, and another engine's load
     * that is not the reader's is refused. Count first, then [acquire] inside [block], so the two are atomic against [onPressure].
     */
    suspend fun <T> synthesizing(voicePackage: NeuralVoicePackage, block: suspend () -> T): T {
        syntheses.update { it + (voicePackage to ((it[voicePackage] ?: 0) + 1)) }
        try {
            return block()
        } finally {
            syntheses.update { counts ->
                val left = (counts[voicePackage] ?: 1) - 1
                if (left > 0) counts + (voicePackage to left) else counts - voicePackage
            }
            // Kept only for this synthesis while in the background (a paused session's look-ahead): the background rule applies again now.
            if (backgrounded.value && !isSynthesizing(voicePackage)) {
                withContext(NonCancellable) { applyBackgroundRule { backgrounded.value && !isSynthesizing(voicePackage) } }
            }
        }
    }

    /** A chapter start begins (the warm-up before the first sentence): the model counts as in use until [chapterStarted]. */
    fun chapterStarting() = chapterStarts.update { it + 1 }

    /** The chapter start ended (the engine has taken over, or it failed). */
    fun chapterStarted() = chapterStarts.update { (it - 1).coerceAtLeast(0) }

    /** [acquire] for callers that only need yes or no (a load they then do or skip). */
    suspend fun admitLoad(voicePackage: NeuralVoicePackage, modelNeedBytes: Long): Boolean =
        acquire(voicePackage, modelNeedBytes) != Admission.REFUSED

    /**
     * The single way in for every use of a model, loaded or not. Under one lock: a model that is loaded is [Admission.LOADED]; a
     * load of it under way is waited for and then asked again (it may have ended by letting the model go); otherwise any other
     * engine that is loaded and idle is let go of (two models are never resident), another that is in use or loading refuses it
     * ([TtsVoiceFallback.OTHER_VOICE_IN_USE], not a fallback), memory is checked as [admit], and it is marked loading
     * ([Admission.LOAD]) so a memory warning before the load itself is remembered. Never call it holding the engine's lock.
     */
    suspend fun acquire(voicePackage: NeuralVoicePackage, modelNeedBytes: Long): Admission {
        val byReader = currentCoroutineContext()[ReaderRequest] != null
        while (true) {
            val verdict = admission.withLock {
                if (voicePackage in loading.value) return@withLock null
                if (residents.value[voicePackage]?.isLoaded?.invoke() == true) return@withLock Admission.LOADED.also {
                    notRefused(voicePackage)
                    // It reads in its own voice again: a later fallback is news (QA-BUG-0292).
                    lastFallback.update { it - voicePackage }
                }
                // In the background only playing, preparing, a chapter start or the reader itself loads a model; a paused session's
                // look-ahead is opportunistic (the next Play reads that sentence again). Not a refusal to tell anyone about.
                if (backgrounded.value && !byReader && !(isPlaying() || isPreparing() || chapterStarts.value > 0)) {
                    Logger.i(tag = TAG) { "not loading ${voicePackage.name}: in the background and nothing plays or prepares" }
                    return@withLock Admission.REFUSED
                }
                for ((other, resident) in residents.value) {
                    if (other == voicePackage) continue
                    val loadingNow = other in loading.value
                    if (loadingNow || (resident.isLoaded() && inUseByOthers(other, byReader))) {
                        Logger.i(tag = TAG) { "refuse ${voicePackage.name}: ${other.name} is ${if (loadingNow) "loading" else "loaded and in use"} (not memory)" }
                        otherVoiceInUse(voicePackage)
                        return@withLock Admission.REFUSED
                    }
                    if (resident.isLoaded()) {
                        Logger.i(tag = TAG) { "releasing ${other.name} before ${voicePackage.name} loads${if (byReader) " (the reader's switch)" else ""}" }
                        resident.release()
                    }
                }
                if (!admit(voicePackage, modelNeedBytes)) return@withLock Admission.REFUSED
                warnedWhileLoading.update { it - voicePackage }
                loading.update { it + voicePackage }
                Admission.LOAD
            }
            if (verdict != null) return verdict
            // Joined a load under way: wait for its end, then ask again; never load what that load may have let go of.
            loading.first { voicePackage !in it }
        }
    }

    /** Another engine holds [other] back: a preparation always does; the reader's own session does not when the reader is the one switching. */
    private fun inUseByOthers(other: NeuralVoicePackage, byReader: Boolean): Boolean =
        isPreparing() || (!byReader && (isReading() || chapterStarts.value > 0 || isSynthesizing(other)))

    /** Whether the model of [voicePackage] may load now, needing about [modelNeedBytes]; false records the fallback. */
    fun admit(voicePackage: NeuralVoicePackage, modelNeedBytes: Long): Boolean {
        val available = probe.availableBytes()
        val verdict = policy.beforeLoad(available, modelNeedBytes)
        Logger.i(tag = TAG) {
            "admit ${voicePackage.name} need=${mb(modelNeedBytes)} margin=${mb(policy.marginBytes)} available=${mb(available)} " +
                "footprint=${mb(probe.footprintBytes())} -> $verdict"
        }
        if (verdict == NeuralVoiceMemoryPolicy.LoadVerdict.LOAD) {
            notRefused(voicePackage)
            return true
        }
        fellBack(voicePackage, TtsVoiceFallback.LOW_MEMORY)
        return false
    }

    /** The model of [voicePackage] threw while loading. */
    fun loadFailed(voicePackage: NeuralVoicePackage, error: Throwable) {
        Logger.e(error, tag = TAG) { "load failed ${voicePackage.name} footprint=${mb(probe.footprintBytes())} available=${mb(probe.availableBytes())}" }
        loadEnded(voicePackage)
        fellBack(voicePackage, TtsVoiceFallback.LOAD_FAILED)
    }

    /** The load of [voicePackage] is over, however it ended (idempotent): it is no longer "loading". */
    fun loadEnded(voicePackage: NeuralVoicePackage) {
        if (loading.updateAndGet { it - voicePackage }.isEmpty()) loadsEnded.tryEmit(Unit)
        warnedWhileLoading.update { it - voicePackage }
    }

    /** Whether [voiceId] fell back to the system voice and has not been given another try (a busy refusal is no fallback). */
    fun hasFallenBack(voiceId: String?): Boolean = voiceId.neuralVoicePackage()
        ?.let { fellBack.value[it] }
        ?.let { it != TtsVoiceFallback.OTHER_VOICE_IN_USE } == true

    /** Why the last load of [voicePackage] was refused ([TtsVoiceFallback.LOW_MEMORY] or [TtsVoiceFallback.OTHER_VOICE_IN_USE]); null when it was not. */
    fun loadRefusal(voicePackage: NeuralVoicePackage?): TtsVoiceFallback? = voicePackage?.let { lastRefusal.value[it] }

    /** Whether the last load of [voicePackage] was refused for lack of memory (not: failed, the other voice in use, or never tried). */
    fun refusedForMemory(voicePackage: NeuralVoicePackage?): Boolean = loadRefusal(voicePackage) == TtsVoiceFallback.LOW_MEMORY

    /** Forget the last load outcome of [voicePackage]: a new preparation of it starts. */
    fun clearLoadOutcome(voicePackage: NeuralVoicePackage) = lastRefusal.update { it - voicePackage }

    private val currentBook = MutableStateFlow<String?>(null)

    /**
     * A reader opened [bookId]. The person is told once per book, so the reason last told is forgotten when the book is another one;
     * the same book again (a reopened or rebuilt reader, a second reader on it) keeps it (QA-BUG-0337).
     */
    fun bookChanged(bookId: String) {
        if (currentBook.getAndUpdate { bookId } != bookId) lastFallback.update { emptyMap() }
    }

    /** A voice of [voicePackage] picked on purpose gets another try; other packages' fallbacks stay. */
    fun clearFallback(voicePackage: NeuralVoicePackage) {
        fellBack.update { it - voicePackage }
        lastFallback.update { it - voicePackage }
    }

    /** A start the user asked for, with [voicePackage] chosen: memory may have recovered since a refusal, so it is asked again ([readerStart]). */
    fun retryAtChapterStart(voicePackage: NeuralVoicePackage) {
        // lastFallback stays: the retry falling back for the same reason again must not raise the notice again (QA-BUG-0292).
        fellBack.update { it - voicePackage }
    }

    /**
     * The system warned, or the app left the screen: idle models go, one in use stays. Atomic with [acquire] (one lock). Backgrounded, a
     * paused session no longer counts: a paused app plays nothing and is suspended, and its model makes it a kill candidate; the next
     * Play loads it again. Playing, starting, preparing or synthesizing keeps it.
     */
    suspend fun onPressure(pressure: NeuralVoiceMemoryPolicy.Pressure) = admission.withLock { pressureUnderLock(pressure) }

    /** [onPressure]'s work; the caller holds [admission]. It never touches the background flag ([enteredBackground] alone sets it). */
    private suspend fun pressureUnderLock(pressure: NeuralVoiceMemoryPolicy.Pressure) {
        // A model still loading is not loaded yet: remember a real warning ([loadFinished] acts on it). Backgrounding is not low memory.
        if (pressure == NeuralVoiceMemoryPolicy.Pressure.MEMORY_WARNING) warnedWhileLoading.update { it + loading.value }
        for ((voicePackage, resident) in residents.value) {
            val loaded = resident.isLoaded()
            val busy = if (pressure == NeuralVoiceMemoryPolicy.Pressure.BACKGROUNDED) {
                isPlaying() || isPreparing() || chapterStarts.value > 0 || isSynthesizing(voicePackage)
            } else {
                isBusy(voicePackage)
            }
            val verdict = policy.onPressure(pressure, loaded, busy)
            Logger.i(tag = TAG) {
                "$pressure ${voicePackage.name} loaded=$loaded busy=$busy footprint=${mb(probe.footprintBytes())} " +
                    "available=${mb(probe.availableBytes())} -> $verdict"
            }
            if (verdict == NeuralVoiceMemoryPolicy.PressureVerdict.RELEASE) {
                resident.release()
                Logger.i(tag = TAG) { "released ${voicePackage.name} footprint=${mb(probe.footprintBytes())} available=${mb(probe.availableBytes())}" }
            }
        }
    }

    /**
     * Call after a successful load, outside the engine's own lock. When a real memory warning came in since [acquire] and nothing
     * is in use, the model is released at once and this returns false (a recorded fallback): the system voice reads instead.
     */
    suspend fun loadFinished(voicePackage: NeuralVoicePackage): Boolean = admission.withLock {
        val warned = voicePackage in warnedWhileLoading.value
        loadEnded(voicePackage)
        if (!warned || isBusy(voicePackage)) return@withLock true
        Logger.i(tag = TAG) { "memory warning during the load of ${voicePackage.name}: released" }
        residents.value[voicePackage]?.release()
        fellBack(voicePackage, TtsVoiceFallback.LOW_MEMORY)
        false
    }

    /** Runs [block] and logs the footprint and what is still available before and after it. */
    suspend fun <T> measured(label: String, block: suspend () -> T): T {
        val footprintBefore = probe.footprintBytes()
        val availableBefore = probe.availableBytes()
        val result = block()
        val footprintAfter = probe.footprintBytes()
        val delta = if (footprintBefore != null && footprintAfter != null) (footprintAfter - footprintBefore) / MB else null
        Logger.i(tag = TAG) {
            "$label footprint ${mb(footprintBefore)} -> ${mb(footprintAfter)} (delta ${delta ?: "?"} MB) " +
                "available ${mb(availableBefore)} -> ${mb(probe.availableBytes())}"
        }
        return result
    }

    /** Admitted or loaded: an earlier refusal of [voicePackage] (memory, or the other voice in use) no longer holds. */
    private fun notRefused(voicePackage: NeuralVoicePackage) {
        lastRefusal.update { it - voicePackage }
        fellBack.update { if (it[voicePackage] == TtsVoiceFallback.OTHER_VOICE_IN_USE) it - voicePackage else it }
    }

    /** Refused only because the other engine is in use: said so (for the reader's voice only), no fallback, and the next ask tries again. */
    private fun otherVoiceInUse(voicePackage: NeuralVoicePackage) {
        lastRefusal.update { it + (voicePackage to TtsVoiceFallback.OTHER_VOICE_IN_USE) }
        if (!isChosen(voicePackage)) return
        fellBack.update { if (voicePackage in it) it else it + (voicePackage to TtsVoiceFallback.OTHER_VOICE_IN_USE) }
    }

    private fun fellBack(voicePackage: NeuralVoicePackage, reason: TtsVoiceFallback) {
        if (reason == TtsVoiceFallback.LOW_MEMORY) lastRefusal.update { it + (voicePackage to reason) }
        // A voice the reader has left (a cancelled prefetch, a preview): no notice, no fallback, no restart.
        if (!isChosen(voicePackage)) {
            Logger.i(tag = TAG) { "${voicePackage.name} $reason: not the reader's voice, nothing recorded" }
            return
        }
        // Compare-and-set, not update { }: a side effect inside update survives its retry, so two racing calls both counted as new.
        while (true) {
            val current = fellBack.value
            val existing = current[voicePackage]
            if (existing != null && existing != TtsVoiceFallback.OTHER_VOICE_IN_USE) return
            if (fellBack.compareAndSet(current, current + (voicePackage to reason))) break
        }
        if (lastFallback.value[voicePackage]?.first == reason) return
        val serial = fallbackSerial.updateAndGet { it + 1 }
        lastFallback.update { it + (voicePackage to (reason to serial)) }
    }

    private fun mb(bytes: Long?): String = bytes?.let { "${it / MB} MB" } ?: "?"

    companion object {
        const val TAG = "NeuralMem"
        private const val MB = 1024L * 1024
    }
}

/** A neural voice gave way to the system voice: which package, and why. */
data class NeuralFallback(val voicePackage: NeuralVoicePackage, val reason: TtsVoiceFallback) {
    /** Whether a reader whose chosen voice is [voiceId] is the one affected (not every open reader is). */
    fun concerns(voiceId: String?): Boolean = voiceId.neuralVoicePackage() == voicePackage
}
