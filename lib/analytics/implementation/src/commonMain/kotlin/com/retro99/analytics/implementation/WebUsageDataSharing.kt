package com.retro99.analytics.implementation

import com.retro99.analytics.api.UsageDataSharing
import com.retro99.base.AppInitializer
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The web's usage data switch (web/analytics provides it; here so commonTest covers it). The web
 * has only PostHog, which asks no question (owner, 2026-10-21): on until turned off, the answer
 * saved in this browser's preferences, applied at start-up and on every change. A dev build never
 * collects, whatever the switch says ([postHogCollects]).
 */
class WebUsageDataSharing(
    private val preferences: Preferences,
    private val isDebug: Boolean,
    private val postHog: PostHogClient,
) : UsageDataSharing, AppInitializer {
    private val saved: Boolean? get() = preferences.getStringOrNull(PreferencesKey.UsageDataSharing)?.toBooleanStrictOrNull()

    override val isAvailable = true
    override val enabled = MutableStateFlow(saved ?: true)

    override fun initialize() = apply()

    override fun setEnabled(enabled: Boolean) {
        preferences.putBoolean(PreferencesKey.UsageDataSharingAnswered, true)
        preferences.putString(PreferencesKey.UsageDataSharing, enabled.toString())
        this.enabled.value = enabled
        apply()
    }

    private fun apply() =
        postHog.applyConsent(postHogCollects(isDebug, preferences.getStringOrNull(PreferencesKey.UsageDataSharing)))
}
