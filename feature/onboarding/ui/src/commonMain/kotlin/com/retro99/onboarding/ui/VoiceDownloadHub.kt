package com.retro99.onboarding.ui

import com.retro99.analytics.api.Analytics
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.nowMillis
import com.retro99.onboarding.domain.OnboardingEventMapper
import com.retro99.onboarding.domain.VoiceRetentionCheck
import com.retro99.reader.domain.ReaderSettingsRepository
import co.touchlab.kermit.Logger
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.NetworkKind
import com.retro99.onboarding.domain.PackSizeCache
import com.retro99.onboarding.domain.SetupVoiceConfig
import com.retro99.onboarding.domain.VoiceEngine
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.OnboardingDefaults
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.VoiceDownloadState
import com.retro99.onboarding.domain.VoiceDownloads
import com.retro99.onboarding.domain.shouldResumeVoiceDownload
import com.retro99.onboarding.domain.PackPhase
import com.retro99.onboarding.domain.VoiceDownloadCoordinator
import com.retro99.onboarding.domain.VoicePackPort
import com.retro99.onboarding.domain.debugNetwork
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.stateIn
import com.retro99.onboarding.domain.megabytes
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

private val log = Logger.withTag("OnboardingVoice")

/** Debug builds only: `metered`, `offline` or `unmetered` replaces what the device says (see [debugNetwork]). */
val DebugVoiceNetworkKey = PreferencesKey.Named("DebugVoiceNetwork")

/** The app-wide voice download: the setup screen and Home's card both read it, so a download outlives the screen. */
@Single
class VoiceDownloadHub(
    @Provided private val port: VoicePackPort,
    @Provided private val preferences: Preferences,
    @Provided buildConfig: BuildConfig,
    @Provided private val analytics: Analytics,
    @Provided private val readerSettings: ReaderSettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val checked = object : VoicePackPort by port {
        override fun network(): NetworkKind =
            debugNetwork(buildConfig.isDebug, preferences.getStringOrNull(DebugVoiceNetworkKey)) ?: port.network()
    }
    val coordinator = VoiceDownloadCoordinator(checked, scope)
    val phase: StateFlow<PackPhase> get() = coordinator.phase

    // One size per engine's pack, each read from the manifest as soon as the network allows.
    private val sizes = VoiceEngine.entries.associateWith { engine ->
        PackSizeCache(object : VoicePackPort by port { override suspend fun totalBytes(): Long? = port.sizeBytes(engine) }, scope)
    }
    private val selected = MutableStateFlow(VoiceEngine.Kokoro)

    /** The selected voice's pack size from the manifest; null until it has been read (offline at first). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val totalBytes: StateFlow<Long?> = selected.flatMapLatest { sizes.getValue(it).totalBytes }.stateIn(scope, SharingStarted.Eagerly, null)

    fun sizeMb(): Int = sizes.getValue(selected.value).mb()

    /** Whole MB of an engine's pack for the voice lists; null until the manifest is read. */
    fun sizeMb(engine: VoiceEngine): Int? = sizes.getValue(engine).totalBytes.value?.let(::megabytes)

    /** Changes when a pack size is read, so a list showing sizes redraws. */
    val sizesRead: StateFlow<List<Long?>> = combine(sizes.values.map { it.totalBytes }) { it.toList() }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _config = MutableStateFlow(port.setupConfig())

    /** The remote recommended voice and shortlist; null until read, and the built-in ones where nothing remote names them. */
    val config: StateFlow<SetupVoiceConfig?> get() = _config

    // Which packs are on the phone, read off the main thread (a file check) and kept; the voice cards ask on every recomposition.
    private val installedNow = MutableStateFlow<Map<VoiceEngine, Boolean>>(emptyMap())
    val installedPacks: StateFlow<Map<VoiceEngine, Boolean>> get() = installedNow
    private val refreshTick = MutableStateFlow(0)
    private val applyLock = Mutex()

    private fun savedSetup() = preferences.getStringOrNull(PreferencesKey.OnboardingState)?.let {
        OnboardingStore(preferences).load(OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "launch" }, { Variant.Fr }))
    }

    init {
        // After a restart the port holds its default voice: follow the voice setup saved before anything wants a download.
        savedSetup()?.let { select(it.voice) }
        // A pack finishing (or failing) changes what is on the phone.
        scope.launch { phase.collect { refreshInstalled() } }
        // Reading a pack size refreshes the manifest, and the manifest carries the remote voice choice.
        scope.launch {
            sizes.values.forEach { cache -> cache.totalBytes.first { it != null } }
            _config.value = port.setupConfig()
        }
    }

    /** Whether the engine's pack is already on the phone (false until the first check has finished). */
    fun installed(engine: VoiceEngine): Boolean = installedNow.value[engine] == true

    /** The real answer, a file check off the calling thread: the mobile data decision at Use never trusts the cached map. */
    private suspend fun readInstalled(engine: VoiceEngine): Boolean = withContext(Dispatchers.Default) { runCatching { port.isInstalled(engine) }.getOrDefault(false) }

    internal suspend fun isVoiceInstalled(voice: VoiceId): Boolean = readInstalled(voice.engine)

    /** Re-reads which packs are on the phone (a pack may have been deleted elsewhere); the setup screen asks on every step entry. Latest request wins. */
    fun refreshInstalled() {
        val mine = refreshTick.updateAndGet { it + 1 }
        scope.launch {
            val read = VoiceEngine.entries.associateWith { readInstalled(it) }
            // Latest request wins: an older check finishing late is dropped, never written over a newer answer.
            applyLock.withLock { if (refreshTick.value == mine) installedNow.value = read }
        }
    }

    /** "Use <voice>" on a metered connection with the pack not on the phone: the person chooses mobile data or Wi-Fi first (the owner's network rule). */
    suspend fun asksMobileData(voice: VoiceId): Boolean = checked.network() == NetworkKind.Metered && !readInstalled(voice.engine)

    fun termsAccepted(engine: VoiceEngine): Boolean = port.termsAccepted(engine)
    fun acceptTerms(engine: VoiceEngine) = port.acceptTerms(engine)

    /** The voice the download follows: another engine's pack replaces the one being watched. */
    fun select(voice: VoiceId) {
        val before = selected.value
        port.select(voice)
        if (voice.engine != before) {
            selected.value = voice.engine
            coordinator.reset()
        }
    }

    /**
     * The one place every start goes through (the setup screen, Home's card, the launch resume): nothing downloads
     * while the selected engine's terms are not accepted. The engine is the one the person picked in setup.
     */
    fun want() {
        if (!port.termsAccepted(selected.value)) { log.i { "want: ${selected.value} not started, terms not accepted" }; recordNotStarted(); return }
        coordinator.want()
    }

    /** A start refused for terms leaves the saved download Idle: Home's card then offers the button and launches do not resume it. */
    private fun recordNotStarted() {
        val s = savedSetup() ?: return
        if (VoiceDownloads.stateOf(s.voiceDownloads, s.voice) !is VoiceDownloadState.Downloading) return
        OnboardingStore(preferences).save(s.copy(voiceDownloads = s.voiceDownloads + (s.voice to VoiceDownloadState.Idle)))
    }

    /** Every app start: a download the OS killed with the app goes on (partial files resume), by the network rule. */
    fun resumeOnLaunch() {
        val saved = savedSetup()
        val resume = shouldResumeVoiceDownload(saved, preferences.getBoolean(OnboardingCardDismissedKey))
        log.i { "launch: resume voice download=$resume voice=${saved?.voice} downloads=${saved?.voiceDownloads}" }
        if (resume) want()
        // Seven days after setup, once: is the voice picked in setup still the reader's voice.
        scope.launch {
            runCatching {
                VoiceRetentionCheck(
                    OnboardingStore(preferences), ::nowMillis,
                    { readerSettings.getReaderSettings().first().ttsVoiceId },
                    { analytics.logEvent(OnboardingEventMapper.toAnalytics(it)) },
                ).run()
            }
        }
    }
    fun downloadNow() {
        if (!port.termsAccepted(selected.value)) return
        coordinator.allowMobileData()
    }
}
