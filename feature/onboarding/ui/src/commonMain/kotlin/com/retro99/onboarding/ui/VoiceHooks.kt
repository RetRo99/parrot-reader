package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.SetupVoice
import com.retro99.onboarding.domain.SetupVoiceCatalog
import com.retro99.onboarding.domain.SetupVoiceChoices
import com.retro99.onboarding.domain.SetupVoiceConfig
import com.retro99.onboarding.domain.VoiceChoiceFlow
import com.retro99.onboarding.domain.VoiceEngine
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.inSheetOrder
import com.retro99.onboarding.domain.resolveSetupVoices

/** What the voice step shows and how a pick is made: the voices this platform and book offer, the remote-or-built-in choice, and the terms flow. */
class VoiceHooks(
    val flow: VoiceChoiceFlow,
    val choices: SetupVoiceChoices?,
    val voices: List<SetupVoice>,
    val sizeMb: (VoiceEngine) -> Int?,
    /** Whether an engine's pack is already on the phone: its cards say so and show no size. */
    val installed: (VoiceEngine) -> Boolean = { false },
) {
    companion object {
        /**
         * [language] is the book's (null: English, which the starter classics are). Both engines run on every platform setup ships on;
         * [termsAccepted] and [accept] are the engine terms' store.
         */
        fun of(
            controller: OnboardingController,
            language: String? = null,
            config: SetupVoiceConfig? = null,
            termsAccepted: () -> Boolean = { true },
            accept: () -> Unit = {},
            sizeMb: (VoiceEngine) -> Int? = { null },
            installed: (VoiceEngine) -> Boolean = { false },
            asksMobileData: suspend (VoiceId) -> Boolean = { false },
            flow: VoiceChoiceFlow = VoiceChoiceFlow(controller, { engine -> !engine.needsTerms || termsAccepted() }, { accept() }, asksMobileData),
        ): VoiceHooks {
            val voices = SetupVoiceCatalog.forLanguage(language, VoiceEngine.entries.toSet())
            val choices = resolveSetupVoices(config, voices)
            return VoiceHooks(flow, choices, choices?.inSheetOrder(voices) ?: voices, sizeMb, installed)
        }
    }
}
