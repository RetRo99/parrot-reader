package com.retro99.onboarding.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.retro99.onboarding.domain.InMemoryOnboardingFlags
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.OnboardingDefaults
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.Variant
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Settings > Help > Replay the tour (QA-BUG-2670): the setup's Welcome, Look and Done again, on a throwaway store, so
 * nothing is saved, imported, downloaded or bought and the real setup state and theme stay as they are.
 */
@Composable
fun ReplayTour(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val controller = remember {
        OnboardingController(
            store = OnboardingStore(ReplayPreferences()),
            defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Day, ModeReason.System), { "replay" }, { Variant.Fr }),
            flags = InMemoryOnboardingFlags(),
            voiceSizeMb = { 0 },
            emit = {},
            replay = true,
        ).also { it.start() }
    }
    val focus = remember { FocusRequester() }
    // Focus the root so Esc works at once, even after a click on the scrim.
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(
        modifier.fillMaxSize().focusRequester(focus).focusable()
            // The screen under the replay must not get a tap, and Esc (web) closes it.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .onPreviewKeyEvent { if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { onClose(); true } else false },
    ) {
        OnboardingContent(
            controller = controller,
            onMode = {},
            onOpenLibrary = onClose,
            bookStep = { _, _ -> },
        )
        // The setup's own Back is off in a replay, so this one alone: Back closes the replay from any step.
        NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = onClose)
    }
}

/** A map-backed store that lives as long as the replay. */
private class ReplayPreferences : Preferences {
    private val values = MutableStateFlow<Map<String, Any>>(emptyMap())
    private fun put(key: PreferencesKey, v: Any) { values.value = values.value + (key.name to v) }

    override fun getStringOrNull(key: PreferencesKey) = values.value[key.name] as? String
    override fun putString(key: PreferencesKey, value: String) = put(key, value)
    override fun observeStringOrNull(key: PreferencesKey): Flow<String?> = values.map { it[key.name] as? String }.distinctUntilChanged()
    override fun getBoolean(key: PreferencesKey, defaultValue: Boolean) = values.value[key.name] as? Boolean ?: defaultValue
    override fun putBoolean(key: PreferencesKey, value: Boolean) = put(key, value)
    override fun observeBoolean(key: PreferencesKey, defaultValue: Boolean): Flow<Boolean> =
        values.map { it[key.name] as? Boolean ?: defaultValue }.distinctUntilChanged()
    override fun getLong(key: PreferencesKey, defaultValue: Long) = values.value[key.name] as? Long ?: defaultValue
    override fun putLong(key: PreferencesKey, value: Long) = put(key, value)
    override fun remove(key: PreferencesKey) { values.value = values.value - key.name }
}
