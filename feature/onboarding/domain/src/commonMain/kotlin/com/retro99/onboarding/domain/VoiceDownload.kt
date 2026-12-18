package com.retro99.onboarding.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the connection costs (spec 8, owner's network rule). Offline is its own kind: nothing can start. */
enum class NetworkKind { Unmetered, Metered, Offline }

enum class StartDecision { AlreadyInstalled, Start, AskMobileData, WaitOffline }

fun decideVoiceStart(network: NetworkKind, mobileAccepted: Boolean, installed: Boolean): StartDecision = when {
    installed -> StartDecision.AlreadyInstalled
    network == NetworkKind.Offline -> StartDecision.WaitOffline
    network == NetworkKind.Metered && !mobileAccepted -> StartDecision.AskMobileData
    else -> StartDecision.Start
}

/** What the pack's transfer is doing, as the platform reports it. */
sealed interface PackProgress {
    data object Idle : PackProgress
    data class Running(val bytes: Long) : PackProgress
    data object Done : PackProgress
    data object Failed : PackProgress
}

/** What the voice step and the library card need from the platform's Kokoro pack (one pack serves Ava, Theo and Mira). */
interface VoicePackPort {
    fun network(): NetworkKind

    /** The voice whose pack the rest of this port is about (size, installed, start, progress); a port with one pack ignores it. */
    fun select(voice: VoiceId) {}

    /** The remote recommended voice and shortlist, when the platform has read them; null: the built-in ones. */
    fun setupConfig(): SetupVoiceConfig? = null

    /** Whether the engine's terms are accepted (always true for an engine without terms). */
    fun termsAccepted(engine: VoiceEngine): Boolean = true
    fun acceptTerms(engine: VoiceEngine) {}
    suspend fun totalBytes(): Long?

    /** An engine's pack size, whichever voice is selected; a port with one pack answers [totalBytes]. */
    suspend fun sizeBytes(engine: VoiceEngine): Long? = totalBytes()
    suspend fun isInstalled(): Boolean

    /** Whether an engine's pack is already on the phone (the voice cards say "On this phone"); a port that cannot tell says no. */
    fun isInstalled(engine: VoiceEngine): Boolean = false

    /** Starts or continues the transfer; calling it while one runs changes nothing. False: it could not start (another preparation is running). */
    fun start(): Boolean
    val state: StateFlow<PackProgress>
}

sealed interface PackPhase {
    data object Idle : PackPhase
    data class Running(val bytes: Long) : PackPhase
    data object AskMobileData : PackPhase
    data object Offline : PackPhase
    data object Installed : PackPhase
    data object Failed : PackPhase
}

/** App-wide: starts the pack download by the network rule and re-checks the network while it waits. */
class VoiceDownloadCoordinator(
    private val port: VoicePackPort,
    private val scope: CoroutineScope,
    private val pollMs: Long = 5_000,
    private val retryMs: Long = 30_000,
) {
    private val _phase = MutableStateFlow<PackPhase>(PackPhase.Idle)
    val phase: StateFlow<PackPhase> get() = _phase
    // Download now holds for one transfer: it ends with that transfer, so a later metered retry asks again.
    private var mobileAccepted = false
    private var job: Job? = null

    /** Starts watching and downloading; calling it while that runs changes nothing. */
    fun want() {
        if (job?.isActive == true) return
        job = scope.launch { run() }
    }

    /** The pack being watched changed (another engine's voice was picked): stop watching the old one and forget its phase. */
    fun reset() {
        job?.cancel()
        job = null
        mobileAccepted = false
        _phase.value = PackPhase.Idle
    }

    /** "Download now": mobile data is accepted until the app closes. */
    fun allowMobileData() {
        mobileAccepted = true
        job?.cancel()
        job = null
        want()
    }

    // shortcut: polls the network instead of listening for changes, fine for one 162 MB download; listen if more downloads use it.
    private suspend fun run() {
        while (true) {
            var wait = pollMs
            when (decideVoiceStart(port.network(), mobileAccepted, port.isInstalled())) {
                StartDecision.AlreadyInstalled -> { _phase.value = PackPhase.Installed; return }
                StartDecision.AskMobileData -> _phase.value = PackPhase.AskMobileData
                StartDecision.WaitOffline -> _phase.value = PackPhase.Offline
                StartDecision.Start -> {
                    if (!port.start()) {
                        // Another preparation holds the pack machinery: the normal retry, never a wait on a state that will not come.
                        _phase.value = PackPhase.Failed
                        delay(retryMs)
                        continue
                    }
                    var ended: PackProgress = PackProgress.Idle
                    var seenRunning = false
                    // The port may still show the last transfer's result right after start(): only what follows a Running counts.
                    port.state.takeWhile { s ->
                        if (s is PackProgress.Running) { seenRunning = true; _phase.value = PackPhase.Running(s.bytes) }
                        if (seenRunning && (s is PackProgress.Done || s is PackProgress.Failed)) ended = s
                        ended == PackProgress.Idle
                    }.collect {}
                    mobileAccepted = false
                    if (ended == PackProgress.Done) { _phase.value = PackPhase.Installed; return }
                    _phase.value = PackPhase.Failed
                    wait = retryMs
                }
            }
            delay(wait)
        }
    }
}

/** What the status text says, before it is turned into words. Sizes in whole MB; [totalMb] null when the manifest is unknown. */
sealed interface VoiceStatus {
    data class Idle(val totalMb: Int?) : VoiceStatus
    data class Downloading(val voice: VoiceId, val doneMb: Int, val totalMb: Int?) : VoiceStatus
    data class MobileData(val voice: VoiceId, val totalMb: Int?) : VoiceStatus
    data class Done(val voice: VoiceId) : VoiceStatus
    data class Failed(val voice: VoiceId) : VoiceStatus
}

fun megabytes(bytes: Long): Int = ((bytes + 500_000) / 1_000_000).toInt()

fun voiceStatus(voice: VoiceId, state: VoiceDownloadState, phase: PackPhase, totalBytes: Long?): VoiceStatus {
    val totalMb = totalBytes?.let(::megabytes)
    return when (state) {
        VoiceDownloadState.Idle -> if (phase == PackPhase.AskMobileData) VoiceStatus.MobileData(voice, totalMb) else VoiceStatus.Idle(totalMb)
        VoiceDownloadState.Done -> VoiceStatus.Done(voice)
        VoiceDownloadState.Failed -> VoiceStatus.Failed(voice)
        is VoiceDownloadState.Downloading -> when (phase) {
            PackPhase.AskMobileData -> VoiceStatus.MobileData(voice, totalMb)
            PackPhase.Offline -> VoiceStatus.Failed(voice)
            else -> VoiceStatus.Downloading(voice, megabytes(state.bytes), totalMb)
        }
    }
}

/** The saved voice state seen through the live pack phase (the library card has no controller). */
fun stateFromPhase(saved: VoiceDownloadState, phase: PackPhase): VoiceDownloadState = when (phase) {
    PackPhase.Installed -> VoiceDownloadState.Done
    is PackPhase.Running -> VoiceDownloadState.Downloading(phase.bytes)
    PackPhase.Failed -> VoiceDownloadState.Failed
    else -> saved
}

/** Home's card (spec 8). */
sealed interface LibraryCard {
    val voice: VoiceId

    data class Preparing(override val voice: VoiceId, val status: VoiceStatus) : LibraryCard

    /** Setup ended without the voice ever starting: the person can start it (a soft button), nothing starts by itself. */
    data class NotStarted(override val voice: VoiceId, val totalMb: Int?) : LibraryCard
    data class Ready(override val voice: VoiceId) : LibraryCard
}

fun libraryCard(
    finished: Boolean,
    dismissed: Boolean,
    voice: VoiceId,
    saved: VoiceDownloadState,
    phase: PackPhase,
    totalBytes: Long?,
): LibraryCard? {
    if (!finished || dismissed) return null
    val state = stateFromPhase(saved, phase)
    val status = voiceStatus(voice, state, phase, totalBytes)
    return when {
        state == VoiceDownloadState.Done -> LibraryCard.Ready(voice)
        status is VoiceStatus.Idle -> LibraryCard.NotStarted(voice, status.totalMb)
        else -> LibraryCard.Preparing(voice, status)
    }
}

/** The debug-build network override (`net=metered|offline|unmetered`), so a check can show the mobile-data rule on an emulator. */
fun debugNetwork(isDebug: Boolean, raw: String?): NetworkKind? =
    if (isDebug) NetworkKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } else null

/** Kokoro speaker name of each first-release voice (`af_heart`, `am_michael`, `af_nova`). */
val VoiceId.kokoroVoiceId: String
    get() = when (this) {
        VoiceId.Theo -> "am_michael"
        VoiceId.Mira -> "af_nova"
        else -> "af_heart"
    }

/** Kokoro speaker of a Kokoro voice (`af_heart` 3, `am_michael` 16, `af_nova` 7 in the pack's voices.bin). */
val VoiceId.kokoroSpeaker: Int
    get() = readerId.removePrefix("kokoro:").toIntOrNull() ?: 3

/**
 * Whether a launch should (re)start the pack download from what was saved, so a download the OS killed with the app goes on
 * (owner: interrupted downloads resume on their own). [dismissed]: the Home card was closed.
 */
fun shouldResumeVoiceDownload(saved: OnboardingState?, dismissed: Boolean): Boolean {
    if (saved == null || dismissed) return false
    val mine = VoiceDownloads.stateOf(saved.voiceDownloads, saved.voice)
    return when (mine) {
        VoiceDownloadState.Done -> false
        VoiceDownloadState.Failed -> true
        is VoiceDownloadState.Downloading -> true
        // Nothing was started: nothing starts by itself (only Use or Skip setup does, spec 8).
        VoiceDownloadState.Idle -> false
    }
}

/** The pack's size, read from the manifest as soon as the network allows and kept; [mb] is 0 until it is known (QA-BUG-2643). */
class PackSizeCache(port: VoicePackPort, scope: CoroutineScope, retryMs: Long = 5_000) {
    private val bytes = MutableStateFlow<Long?>(null)
    val totalBytes: StateFlow<Long?> get() = bytes
    fun mb(): Int = bytes.value?.let(::megabytes) ?: 0

    init {
        scope.launch {
            while (bytes.value == null) {
                bytes.value = runCatching { port.totalBytes() }.getOrNull()
                if (bytes.value == null) delay(retryMs)
            }
        }
    }
}

/**
 * The browser's connection as a [NetworkKind]. Without the Network Information API (Safari, Firefox) the connection is unknown, and unknown
 * asks first like iPhone does. [type] is the API's `type` and [effectiveType] its `effectiveType`; either may be missing.
 */
fun webNetworkKind(online: Boolean, apiPresent: Boolean, saveData: Boolean, type: String?, effectiveType: String?): NetworkKind = when {
    !online -> NetworkKind.Offline
    !apiPresent || saveData -> NetworkKind.Metered
    type == "wifi" || type == "ethernet" -> NetworkKind.Unmetered
    type != null -> NetworkKind.Metered // cellular, or a type that says nothing about cost
    effectiveType == "slow-2g" || effectiveType == "2g" -> NetworkKind.Metered
    else -> NetworkKind.Unmetered
}
