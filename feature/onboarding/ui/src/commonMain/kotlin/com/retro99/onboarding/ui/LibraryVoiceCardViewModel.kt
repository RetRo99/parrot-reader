package com.retro99.onboarding.ui

import androidx.lifecycle.ViewModel
import co.touchlab.kermit.Logger
import com.github.michaelbull.result.get
import androidx.lifecycle.viewModelScope
import com.retro99.books.domain.StarterLibrary
import com.retro99.onboarding.domain.LibraryCard
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingDefaults
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.PackPhase
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.VoiceDownloads
import com.retro99.onboarding.domain.VoiceEngine
import com.retro99.onboarding.domain.libraryCard
import com.retro99.onboarding.domain.shouldResumeVoiceDownload
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.domain.ReaderSettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided

val OnboardingCardDismissedKey = PreferencesKey.Named("OnboardingCardDismissed")

/** Home's card (spec 8): only for people who finished setup, until they press Play once the voice is ready. */
@KoinViewModel
class LibraryVoiceCardViewModel(
    @Provided private val preferences: Preferences,
    @Provided private val hub: VoiceDownloadHub,
    @Provided private val readerSettings: ReaderSettingsRepository,
    @Provided private val starterLibrary: StarterLibrary,
) : ViewModel() {
    // No saved setup means this person never went through onboarding: no card.
    private fun load() = preferences.getStringOrNull(PreferencesKey.OnboardingState)?.let {
        OnboardingStore(preferences).load(OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "card" }, { Variant.Fr }))
    }
    private val savedFlow = MutableStateFlow(load())
    private var saved: OnboardingState?
        get() = savedFlow.value
        set(v) { savedFlow.value = v }
    private val dismissed = MutableStateFlow(preferences.getBoolean(OnboardingCardDismissedKey))

    val card: StateFlow<LibraryCard?> = combine(hub.phase, hub.totalBytes, dismissed, savedFlow, ::cardState)
        .stateIn(viewModelScope, SharingStarted.Eagerly, cardState(hub.phase.value, hub.totalBytes.value, dismissed.value, saved))

    private fun cardState(phase: PackPhase, total: Long?, gone: Boolean, state: OnboardingState?): LibraryCard? =
        state?.let { libraryCard(it.finished, gone, it.voice, VoiceDownloads.stateOf(it.voiceDownloads, it.voice), phase, total) }

    fun matchesSetupBook(libraryBookId: String, title: String, author: String?): Boolean {
        val state = saved ?: return false
        state.ownBook?.let { return it.libraryBookId == libraryBookId }
        val starter = StarterBooks.of(state.book ?: state.variant)
        return starter.title == title && starter.author == author
    }

    init {
        // After a restart nothing else is running the download: start it again (the partial files resume).
        if (shouldResumeVoiceDownload(saved, dismissed.value)) { hub.want(); saved = load() }
        // A skip saved its starter book as owed but the app stopped before it went in: add it now.
        saved?.let { s ->
            viewModelScope.launch {
                finishOwedStarter(s, starterLibrary, { OnboardingStore(preferences).load(OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "card" }, { Variant.Fr })) }) { done ->
                    OnboardingStore(preferences).save(done)
                    saved = done
                }
            }
        }
    }

    fun downloadNow() = hub.downloadNow()

    /** The voice whose terms the card asks for before it downloads; null when none is asked. */
    private val _termsFor = MutableStateFlow<VoiceEngine?>(null)
    val termsFor: StateFlow<VoiceEngine?> get() = _termsFor

    fun acceptTerms() {
        val engine = _termsFor.value ?: return
        hub.acceptTerms(engine)
        _termsFor.value = null
        downloadVoice()
    }

    fun declineTerms() { _termsFor.value = null }

    fun termsSizeMb(engine: VoiceEngine): Int? = hub.sizeMb(engine)

    /** The soft "Download the voice" button: remembers the download (so a restart resumes it) and starts it by the network rule. */
    fun downloadVoice() {
        val s = saved ?: return
        if (!hub.termsAccepted(s.voice.engine)) { _termsFor.value = s.voice.engine; return }
        val started = s.copy(voiceDownloads = VoiceDownloads.start(s.voiceDownloads, s.voice))
        OnboardingStore(preferences).save(started)
        saved = started
        hub.select(s.voice)
        hub.want()
    }

    private var playJob: Job? = null

    /** The named Play button explicitly selects that voice before asking Home to listen. */
    fun playWithVoice(then: () -> Unit) {
        val ready = card.value as? LibraryCard.Ready ?: return
        val setup = saved?.takeIf { it.voice == ready.voice } ?: return
        if (dismissed.value || playJob?.isActive == true) return
        playJob = viewModelScope.launch {
            if (!hub.isVoiceInstalled(ready.voice)) {
                hub.want()
                return@launch
            }
            try {
                val settings = readerSettings.getReaderSettings().first()
                val selected = applyOnboardingVoice(settings, ready.voice, setup.speed).copy(ttsVoiceId = ready.voice.readerId)
                if (selected != settings && readerSettings.saveReaderSettings(selected).get() == null) return@launch
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Logger.w(tag = "OnboardingVoice", throwable = e) { "Home could not select the setup voice" }
                return@launch
            }
            dismiss()
            then()
        }
    }

    private fun dismiss() {
        preferences.putBoolean(OnboardingCardDismissedKey, true)
        dismissed.value = true
    }
}
