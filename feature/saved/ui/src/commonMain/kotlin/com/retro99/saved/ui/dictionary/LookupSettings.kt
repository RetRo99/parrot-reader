package com.retro99.saved.ui.dictionary

import com.retro99.base.ui.lookup.LookupChoice
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.retro99.base.ui.lookup.TextHandoff
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** What "Look up in..." and Translate do, kept on this device. Defaults: Parrot's dictionary, Translate on, Google Translate on web. */
@Single
class LookupSettings(private val preferences: Preferences) {
    var choice: LookupChoice
        get() = LookupChoice.parse(preferences.getStringOrNull(PreferencesKey.LookupChoice))
        set(value) = preferences.putString(PreferencesKey.LookupChoice, value.key)

    fun observeChoice(): Flow<LookupChoice> = preferences.observeStringOrNull(PreferencesKey.LookupChoice).map(LookupChoice::parse)

    var webTranslator: String?
        get() = preferences.getStringOrNull(PreferencesKey.WebTranslator)
        set(value) = if (value == null) preferences.remove(PreferencesKey.WebTranslator) else preferences.putString(PreferencesKey.WebTranslator, value)

    fun observeWebTranslator(): Flow<String?> = preferences.observeStringOrNull(PreferencesKey.WebTranslator)

    var translateEnabled: Boolean
        get() = preferences.getBoolean(PreferencesKey.TranslateEnabled, true)
        set(value) = preferences.putBoolean(PreferencesKey.TranslateEnabled, value)

    fun observeTranslateEnabled(): Flow<Boolean> = preferences.observeBoolean(PreferencesKey.TranslateEnabled, true)

    var translateNoticeAccepted: Boolean
        get() = preferences.getBoolean(PreferencesKey.TranslateNoticeAccepted, false)
        set(value) = preferences.putBoolean(PreferencesKey.TranslateNoticeAccepted, value)
}

/** The platform's hand-over, reachable from common Compose code (the platform module's own definition is invisible to Koin's compile-time check there). */
@Single
class LookupPlatform(@Provided val handoff: TextHandoff)
