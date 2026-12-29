package com.retro99.analytics.implementation

import co.touchlab.kermit.Logger
import com.retro99.analytics.api.UsageDataSharing
import com.retro99.base.AppInitializer
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Firebase Analytics collects only where the usage switch is on and the device is no emulator, simulator or Test Lab robot
 * ([isInternalDevice]), so Firebase stops counting those as users too (QA-BUG-3345). Crashlytics keeps the switch alone.
 */
internal fun firebaseAnalyticsOn(on: Boolean, internalDevice: Boolean): Boolean = on && !internalDevice

/** Turns both Firebase SDKs on or off; turning off also drops reports kept from before. */
fun applyFirebaseCollection(
    on: Boolean,
    setAnalytics: (Boolean) -> Unit,
    setCrashlytics: (Boolean) -> Unit,
    deleteUnsentReports: () -> Unit,
) {
    setAnalytics(on)
    setCrashlytics(on)
    // A crash kept from before a "no" must not go out after a later "yes".
    if (!on) deleteUnsentReports()
}

/**
 * The saved answer, else on: everyone shares until they turn the switch off (owner, 2026-11-12,
 * no question in any region). [apply] turns Firebase collection on or off: at start-up (the
 * manifest and Info.plist keep it off until then) and on every change. Debug builds always apply off. Building it reads nothing: the app graph creates
 * every initializer, also in host tests with no Firebase.
 */
class UsageDataSharingManager(
    private val preferences: Preferences,
    isDebug: () -> Boolean,
    private val apply: (Boolean) -> Unit,
) : UsageDataSharing, AppInitializer {
    private val isDebug by lazy(isDebug)
    private val saved: Boolean? get() = preferences.getStringOrNull(PreferencesKey.UsageDataSharing)?.toBooleanStrictOrNull()

    override val isAvailable = true
    override val enabled: MutableStateFlow<Boolean> by lazy { MutableStateFlow(saved ?: true) }

    override fun initialize() {
        // Firebase keeps its own stored "on" across launches and beats the manifest's off, so save the default once.
        if (saved == null) preferences.putString(PreferencesKey.UsageDataSharing, true.toString())
        applyCollection()
    }

    override fun setEnabled(enabled: Boolean) {
        preferences.putBoolean(PreferencesKey.UsageDataSharingAnswered, true)
        preferences.putString(PreferencesKey.UsageDataSharing, enabled.toString())
        this.enabled.value = enabled
        applyCollection()
    }

    private fun applyCollection() {
        val on = !isDebug && enabled.value
        Logger.i("UsageData") { "collection ${if (on) "on" else "off"} (switch ${enabled.value}, debug $isDebug)" }
        apply(on)
    }
}
