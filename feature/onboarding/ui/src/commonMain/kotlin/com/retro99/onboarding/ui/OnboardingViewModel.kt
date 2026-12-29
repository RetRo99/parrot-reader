package com.retro99.onboarding.ui

import co.touchlab.kermit.Logger
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.analytics.api.Analytics
import com.retro99.books.domain.BookExcerptReader
import com.retro99.books.domain.StarterLibrary
import com.retro99.books.domain.model.BookDomainModel.LibraryBook
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.books.domain.usecase.ImportEpubUseCase
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.nowMillis
import com.retro99.onboarding.domain.SetupSource
import com.retro99.onboarding.domain.SetupVoiceCatalog
import com.retro99.onboarding.domain.VoiceChoiceFlow
import com.retro99.onboarding.domain.VoiceEngine
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.resolveSetupVoices
import com.retro99.login.domain.usecase.SkipLoginUseCase
import com.retro99.onboarding.domain.DebugOnboarding
import com.retro99.onboarding.domain.InMemoryOnboardingFlags
import com.retro99.onboarding.domain.DownloadFailure
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.PackPhase
import com.retro99.onboarding.domain.VoiceDownloadState
import com.retro99.onboarding.domain.VoiceDownloads
import com.retro99.onboarding.domain.VoiceStatus
import com.retro99.onboarding.domain.megabytes
import com.retro99.onboarding.domain.voiceStatus
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.OnboardingDefaults
import com.retro99.onboarding.domain.OnboardingEventMapper
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.PaywallPlans
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.VariantAssignment
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.domain.ReaderSettingsRepository
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.size
import com.github.michaelbull.result.get
import com.retro99.onboarding.domain.OwnBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

enum class FileStatus { Idle, Importing, Added, Failed }

/** The key of the debug-only override (see [DebugOnboarding]). */
val DebugOnboardingKey = PreferencesKey.Named("DebugOnboarding")

private val log = Logger.withTag("OnboardingVoice")

/**
 * Holds the one [OnboardingController] for the screen, and applies what the person picks to the app: the theme
 * at once, the reader text size and voice when setup ends. The name and size of an added file are kept in the saved setup (on this
 * device only) so the next steps can show it; they are never logged or sent. Setup connects no server (R7).
 */
@OptIn(ExperimentalUuidApi::class)
@KoinViewModel
class OnboardingViewModel(
    @Provided private val preferences: Preferences,
    @Provided buildConfig: BuildConfig,
    @Provided private val analytics: Analytics,
    @Provided private val readerSettings: ReaderSettingsRepository,
    @Provided private val skipLogin: SkipLoginUseCase,
    @Provided private val importEpub: ImportEpubUseCase,
    @Provided private val getBook: GetBookByUuidUseCase,
    @Provided private val starterLibrary: StarterLibrary,
    @Provided private val voiceHub: VoiceDownloadHub,
    @Provided private val excerptReader: BookExcerptReader,
    @InjectedParam detected: ModeChoice,
) : ViewModel() {
    val isDebug = buildConfig.isDebug
    private val debug = DebugOnboarding.forBuild(buildConfig.isDebug, preferences.getStringOrNull(DebugOnboardingKey))

    private val flags = InMemoryOnboardingFlags(paywall = debugPaywallConfig(debug.paywall))

    val controller = OnboardingController(
        store = OnboardingStore(preferences),
        defaults = OnboardingDefaults(
            detectedMode = debug.theme?.let { ModeChoice(it, ModeReason.Device) } ?: detected,
            newInstallId = { Uuid.random().toString() },
            variantFor = { VariantAssignment.assign(it) },
            variantOverride = debug.variant,
            // A new setup starts on the recommended voice (M5 unless the remote config names another); a saved setup keeps its own.
            voice = resolveSetupVoices(voiceHub.config.value, SetupVoiceCatalog.forLanguage(null, VoiceEngine.entries.toSet()))?.recommended?.id ?: VoiceId.Ava,
        ),
        flags = flags,
        voiceSizeMb = { voiceHub.sizeMb() },
        termsAccepted = voiceHub::termsAccepted,
        now = ::nowMillis,
        emit = { analytics.logEvent(OnboardingEventMapper.toAnalytics(it)) },
    )

    private val purchase = PlanPurchaseModel(viewModelScope, analytics::logEvent, debugPurchase(debug.paywall))

    /** The `plan` step's plans and purchase; a purchase that goes through picks the plan and moves on, unless the person has left the step. */
    val planHooks = PlanHooks(PaywallPlans.withFree(flags.paywall().plans), purchase.state) { id ->
        purchase.buy(id) {
            if (controller.state.value.stepId == StepId.Plan) {
                controller.choosePlan(it)
                controller.next()
            }
        }
    }

    init {
        // Leaving `plan` drops a purchase in flight, so neither its pending state nor a late result shows on another step.
        // The plan step is the paid-tier offer (QA-BUG-3301): paywall_viewed once per time it is shown.
        viewModelScope.launch {
            controller.state.collect {
                purchase.planStepShown(it.stepId == StepId.Plan)
                if (it.stepId != StepId.Plan) purchase.cancel()
            }
        }
    }

    private val _file = MutableStateFlow(FileStatus.Idle)
    val file: StateFlow<FileStatus> get() = _file

    /** The book being added (its file name and title, before the import has read it): the card shows it with "Preparing". */
    private val _pending = MutableStateFlow<OwnBook?>(null)
    val pending: StateFlow<OwnBook?> get() = _pending

    /** The added book's author, cover and first lines for the card (not saved): "Preparing" first, then what was read from the file; null with no book. */
    private val _ownPreview = MutableStateFlow<OwnBookPreview?>(null)
    val ownPreview: StateFlow<OwnBookPreview?> get() = _ownPreview

    init {
        viewModelScope.launch {
            controller.state.map { it.ownBook?.libraryBookId }.distinctUntilChanged().collectLatest { id ->
                if (id == null) { _ownPreview.value = null; return@collectLatest }
                _ownPreview.value = OwnBookPreview(text = PreviewText.Preparing)
                val preview = try {
                    loadOwnBookPreview(libraryBook(id), excerptReader)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    log.w { "no preview of the added book: ${e.message}" }
                    OwnBookPreview()
                }
                log.i { "book preview: author=${preview.author != null} cover=${preview.coverUrl != null} text=${preview.text::class.simpleName}" }
                _ownPreview.value = preview
            }
        }
    }

    val voiceStatus: StateFlow<VoiceStatus> = combine(controller.state, voiceHub.phase, voiceHub.totalBytes) { s, phase, total ->
        voiceStatus(s.voice, VoiceDownloads.stateOf(s.voiceDownloads, s.voice), phase, total)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, VoiceStatus.Idle(null))

    fun downloadVoiceNow() = voiceHub.downloadNow()

    /** The voice step's choice: remote or built-in recommendation, the voices of this platform and the terms flow. */
    val voiceFlow = VoiceChoiceFlow(controller, voiceHub::termsAccepted, voiceHub::acceptTerms, voiceHub::asksMobileData)
    val voiceConfig get() = voiceHub.config
    val voiceSizesRead get() = voiceHub.sizesRead
    fun voiceSizeMb(engine: VoiceEngine): Int? = voiceHub.sizeMb(engine)
    val voiceInstalledPacks get() = voiceHub.installedPacks
    fun voiceInstalled(engine: VoiceEngine): Boolean = voiceHub.installed(engine)
    fun refreshVoicePacks() = voiceHub.refreshInstalled()

    /** The pack's progress goes to whichever voice is downloading (one pack serves all three); a download that failed earlier starts again when the pack does. */
    private fun followVoicePack() {
        viewModelScope.launch {
            var logged: VoiceId? = null
            combine(controller.state, voiceHub.phase) { s, phase -> s to phase }.collect { (s, phase) ->
                val active = VoiceDownloads.active(s.voiceDownloads)
                voiceHub.select(s.voice) // the pack of the picked voice is the one downloaded and shown
                if (active != logged) { logged = active; log.i { "voice pack download wanted: ${active?.id ?: "none"}" } }
                if (active != null) voiceHub.want()
                when {
                    phase is PackPhase.Running && active != null -> controller.downloadProgress(active, phase.bytes)
                    phase is PackPhase.Running && VoiceDownloads.stateOf(s.voiceDownloads, s.voice) == VoiceDownloadState.Failed -> controller.commitVoice()
                    phase == PackPhase.Installed && active != null -> controller.downloadFinished(active)
                    phase == PackPhase.Failed && active != null -> controller.downloadFailed(active, DownloadFailure.Other)
                }
            }
        }
    }

    init {
        followVoicePack()
        controller.start()
        debug.speed?.let(controller::setSpeed)
        debug.voice?.let(controller::chooseVoice)
        // A debug-simulated mode is applied too; a real fresh install is left on System (which follows the device).
        if (debug.theme != null) applyTheme(controller.state.value.theme)
    }

    fun setMode(theme: OnboardingTheme) {
        controller.setMode(theme)
        applyTheme(theme)
    }

    private fun applyTheme(theme: OnboardingTheme) = preferences.putString(PreferencesKey.ThemeMode, themeModeFor(theme).key)

    /** "Open my library": setup ends, the text size reaches the reader, and the person enters as a guest. */
    fun finish(onFinished: () -> Unit) {
        if (!startLeaving()) return
        val s = controller.state.value
        controller.finish()
        skipLogin()
        viewModelScope.launch {
            applyTextSize(s.textSize)
            // The picked classic goes in before the library opens (still owed if the app stops first); a failure never stops it.
            addStarterAfterSkip(starterLibrary, starterToAdd(s, startReading = false))
            controller.starterSettled()
            onFinished()
        }
    }

    /**
     * Skip confirmed (setup is already finished and saved): the guest entry, the text size, and the starter book the dialog named,
     * waited for so leaving the screen cannot cancel it. A failed add never stops the library from opening.
     */
    fun afterSkip(onFinished: () -> Unit) {
        if (!startLeaving()) return
        val s = controller.state.value
        controller.leftBySkip()
        skipLogin()
        viewModelScope.launch {
            applyTextSize(s.textSize)
            addStarterAfterSkip(starterLibrary, starterToAdd(s, startReading = false))
            controller.starterSettled()
            onFinished()
        }
    }

    /** A source row on the book step: that source's connect screen opens over setup, which stays on step 2 unfinished (QA-BUG-2890). */
    fun connectSource(source: SetupSource, onPicked: (SetupSource) -> Unit) {
        controller.pickSource(source)
        log.i { "source picked on step 2: ${source.id}; setup stays on ${controller.state.value.stepId.id}" }
        onPicked(source)
    }

    private var leaving = false

    /** Setup ends once: a second tap, or a skip that also finished the saved state, must not leave twice. */
    private fun startLeaving(): Boolean = !leaving.also { leaving = true }

    private suspend fun applyTextSize(size: Int) {
        if (size != OnboardingState.DEFAULT_TEXT_SIZE) bestEffort {
            val settings = readerSettings.getReaderSettings().first()
            readerSettings.saveReaderSettings(settings.copy(fontSize = readerFontScale(size)))
        }
    }

    /**
     * "Start reading": setup ends like "Go to my library" (saved, text size applied), the chosen voice and speed go to the reader's Listen
     * settings, and the book opens through [onOpen] with its library id: the added file, or the starter that was just put in. Nothing plays.
     * With no id to open ([onFinished]) the library opens instead.
     */
    fun startReading(onOpen: (String) -> Unit, onFinished: () -> Unit) {
        if (!startLeaving()) return
        val s = controller.state.value
        controller.finish()
        skipLogin()
        viewModelScope.launch {
            applyTextSize(s.textSize)
            var bookId = s.ownBook?.libraryBookId
            addStarterAfterSkip(starterLibrary, starterToAdd(s, startReading = true), onBook = { bookId = it })
            applyVoice(s.voice, s.speed)
            controller.starterSettled()
            log.i { "start reading: book=${bookId ?: "none"} voice=${s.voice.id} speed=${s.speed}" }
            bookId?.let(onOpen) ?: onFinished()
        }
    }

    /** The reader keeps a voice it already has ([applyOnboardingVoice]); otherwise the chosen one is ready in its Listen control. */
    private suspend fun applyVoice(voice: VoiceId, speed: Float) = bestEffort {
        val settings = readerSettings.getReaderSettings().first()
        val updated = applyOnboardingVoice(settings, voice, speed)
        if (updated != settings) readerSettings.saveReaderSettings(updated)
    }

    private suspend fun libraryBook(libraryBookId: String): LibraryBook? = getBook(LOCAL_SERVER_ID, libraryBookId).first().get() as? LibraryBook

    /** The title the import read from the book, or null (the card then falls back to the file name). */
    private suspend fun libraryTitle(libraryBookId: String): String? = try {
        libraryBook(libraryBookId)?.title
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        log.w { "no library title for the added book: ${e.message}" }
        null
    }

    fun importFile(file: PlatformFile) {
        _file.value = FileStatus.Importing
        _pending.value = OwnBook(null, ownBookTitle(null, file.name), file.name, null)
        viewModelScope.launch {
            _file.value = try {
                val imported = importEpub(file).get()
                if (imported == null) FileStatus.Failed else {
                    val name = file.name
                    val size = runCatching { file.size() }.getOrNull()?.takeIf { it > 0 }
                    controller.chooseOwnBook(OwnBook(imported.libraryBookId, ownBookTitle(libraryTitle(imported.libraryBookId), name), name, size))
                    FileStatus.Added
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                FileStatus.Failed
            }
            _pending.value = null
        }
    }
}
