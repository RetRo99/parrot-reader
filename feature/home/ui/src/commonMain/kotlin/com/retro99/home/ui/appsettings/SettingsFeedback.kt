package com.retro99.home.ui.appsettings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.material3.Text
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.retro99.base.ui.compose.Ember
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.app_settings_try_again

@Composable
internal fun SettingsRetryMessage(message: String, modifier: Modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp), onRetry: () -> Unit) {
    EmberMessageBox(message, modifier = modifier, isError = true) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(focus) { focus.requestFocus() }
        EmberButton(stringResource(StringRes.app_settings_try_again), onClick = onRetry, style = EmberButtonStyle.Text, modifier = Modifier.focusRequester(focus))
    }
}

@Composable
internal fun SettingsOutcome(message: String) {
    EmberMessageBox(message, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics {
        liveRegion = LiveRegionMode.Polite
    })
}

@Composable
internal fun SettingsScope(message: String) {
    Text(
        text = message,
        style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp),
        color = Ember.colors.ink2,
        modifier = Modifier.padding(start = 36.dp, end = 36.dp, top = 8.dp),
    )
}
