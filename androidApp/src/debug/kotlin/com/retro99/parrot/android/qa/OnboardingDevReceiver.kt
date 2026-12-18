package com.retro99.parrot.android.qa

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.retro99.onboarding.ui.DebugOnboardingKey
import com.retro99.onboarding.ui.DebugVoiceNetworkKey
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/**
 * Debug builds only: forces first-run onboarding, simulates a mode and picks the starter book.
 * `adb shell am broadcast -n <pkg>/com.retro99.parrot.android.qa.OnboardingDevReceiver --es value force,eink,book=md`
 * `--ez dump true` logs the stored key names (tag OnboardingKeys) and changes nothing.
 * (parts: `force`, `night|day|eink`, `book=pp|md|fr|je`, `speed=0.5..3`, `voice=ava|theo|mira`; an empty value clears it). Setting it forgets the saved setup,
 * so the next launch starts at Welcome. Force-stop the app after, so the start runs the check again.
 */
class OnboardingDevReceiver : BroadcastReceiver(), KoinComponent {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = get<Preferences>()
        if (intent.getBooleanExtra("dump", false)) {
            // Key names only (profile and account ids masked), never values: used to find what a fresh launch writes by itself (docs/onboarding/r2-plan.md).
            android.util.Log.d("OnboardingKeys", com.retro99.onboarding.ui.maskKeyNames(prefs.keyNames()).joinToString("\n"))
            return
        }
        if (intent.hasExtra("net")) {
            // `--es net metered|offline|unmetered` replaces the network the voice download sees; empty clears it. Changes nothing else.
            val net = intent.getStringExtra("net").orEmpty()
            if (net.isBlank()) prefs.remove(DebugVoiceNetworkKey) else prefs.putString(DebugVoiceNetworkKey, net)
            return
        }
        val value = intent.getStringExtra("value").orEmpty()
        if (value.isBlank()) prefs.remove(DebugOnboardingKey) else prefs.putString(DebugOnboardingKey, value)
        prefs.remove(PreferencesKey.OnboardingState)
    }
}
