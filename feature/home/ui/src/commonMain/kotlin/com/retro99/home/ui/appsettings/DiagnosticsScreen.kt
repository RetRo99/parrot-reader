package com.retro99.home.ui.appsettings

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.retro99.base.formatByteSize
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.analytics.api.AppSettingsAnalyticsEvent
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.compose.verticalScrollOnPage
import com.retro99.base.ui.compose.dayAndTimeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import resources.translations.diagnostics_keep_tab_log
import resources.translations.diagnostics_nothing_to_share
import resources.translations.diagnostics_nothing_to_clear
import resources.translations.diagnostics_saved_when
import resources.translations.diagnostics_saved_logs
import resources.translations.diagnostics_no_saved_logs
import resources.translations.diagnostics_saved_earlier
import resources.translations.diagnostics_read_failed
import resources.translations.diagnostics_tab_logging_off
import resources.translations.diagnostics_show_logs_on
import resources.translations.diagnostics_show_logs_off
import resources.translations.diagnostics_crashes_only_web_disabled
import resources.translations.diagnostics_clear_confirm_body_web
import resources.translations.app_settings_inline_save_failed
import resources.translations.diagnostics_log_scope_device
import resources.translations.diagnostics_log_scope_web
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogFocus
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import resources.translations.app_settings_log_operation_failed
import resources.translations.app_settings_logs_cleared
import resources.translations.app_settings_no_logs
import resources.translations.diagnostics_clear_confirm_action
import resources.translations.diagnostics_clear_confirm_body
import resources.translations.diagnostics_clear_confirm_title
import resources.translations.diagnostics_clear_logs
import resources.translations.diagnostics_clear_logs_subtitle
import resources.translations.diagnostics_crashes_only
import resources.translations.diagnostics_crashes_only_disabled
import resources.translations.diagnostics_crashes_only_subtitle
import resources.translations.diagnostics_intro
import resources.translations.diagnostics_intro_web
import resources.translations.diagnostics_no_logs_logging_off
import org.jetbrains.compose.resources.StringResource
import com.retro99.base.ui.platform.isWebPlatform
import resources.translations.diagnostics_save_logs
import resources.translations.diagnostics_share_logs
import resources.translations.diagnostics_share_logs_subtitle
import resources.translations.general_cancel
import resources.translations.settings_diagnostics_title

/** Diagnostics: file logging options and the log-file actions. */
@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** False in wide web Settings' pane, which draws the heading and the way back itself. */
    showTitle: Boolean = true,
    viewModel: DiagnosticsViewModel = koinViewModel(),
) {
    BaseScreen(
        modifier = modifier,
        viewModel = viewModel,
    ) { viewState, intentDispatcher ->
        DiagnosticsScreenContent(
            viewState = viewState,
            onBack = onBack,
            intentDispatcher = intentDispatcher,
            showTitle = showTitle,
        )
    }
}

/** Nothing to share: with logging off, say how to turn it on (08-settings.md P2). */
internal fun noLogsMessage(isLoggingEnabled: Boolean): StringResource =
    if (isLoggingEnabled) StringRes.app_settings_no_logs else StringRes.diagnostics_no_logs_logging_off

/** The web keeps its log in memory only (web/analytics PlatformAnalyticsModule.wasmJs.kt). */
internal fun diagnosticsIntro(isWeb: Boolean): StringResource =
    if (isWeb) StringRes.diagnostics_intro_web else StringRes.diagnostics_intro

@Composable
internal fun DiagnosticsScreenContent(
    viewState: DiagnosticsViewState,
    onBack: () -> Unit,
    intentDispatcher: IntentDispatcher<DiagnosticsIntent>,
    showTitle: Boolean,
    modifier: Modifier = Modifier,
    isWeb: Boolean = isWebPlatform(),
) {
    val colors = Ember.colors
    val logs = viewState.savedLogs
    val logError = stringResource(StringRes.app_settings_log_operation_failed)
    val saveError = stringResource(StringRes.app_settings_inline_save_failed)
    val clearFocus = remember { FocusRequester() }
    val statusFocus = remember { FocusRequester() }
    var returnClearFocus by remember { mutableStateOf(false) }
    val dismissClear = {
        returnClearFocus = true
        intentDispatcher(DiagnosticsIntent.OnClearLogsDismissed)
    }
    LaunchedEffect(viewState.showClearLogsConfirmation) {
        if (!viewState.showClearLogsConfirmation && returnClearFocus) {
            returnClearFocus = false
            if (logs != null) clearFocus.requestFocus()
        }
    }

    LaunchedEffect(viewState.showLogsClearedMessage) {
        if (viewState.showLogsClearedMessage && !viewState.failedToReadLogs) statusFocus.requestFocus()
    }

    LaunchedEffect(viewState.isLoggingEnabled) {
        intentDispatcher(DiagnosticsIntent.RefreshSavedLogs)
        while (viewState.isLoggingEnabled && isActive) {
            delay(1000)
            intentDispatcher(DiagnosticsIntent.RefreshSavedLogs)
        }
    }

    if (viewState.showClearLogsConfirmation) {
        EmberDialog(
            onDismissRequest = dismissClear,
            title = stringResource(StringRes.diagnostics_clear_confirm_title),
            focus = EmberDialogFocus.Title,
            body = AnnotatedString(stringResource(if (isWeb) StringRes.diagnostics_clear_confirm_body_web else StringRes.diagnostics_clear_confirm_body)),
            actions = listOf(
                EmberDialogAction(
                    label = stringResource(StringRes.general_cancel),
                    style = EmberDialogActionStyle.Neutral,
                    onClick = dismissClear,
                ),
                EmberDialogAction(
                    label = stringResource(StringRes.diagnostics_clear_confirm_action),
                    style = EmberDialogActionStyle.Destructive,
                    onClick = { intentDispatcher(DiagnosticsIntent.OnClearLogsConfirmed) },
                ),
            ),
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScrollOnPage()
                .padding(bottom = 24.dp)
                // Wide: the scrolling area stays full width, its content centred at the reading-column width.
                .then(if (LocalWindowWidthClass.current != WindowWidthClass.Compact) Modifier.centredMaxWidth(contentMaxWidth) else Modifier),
        ) {
            if (showTitle) EmberTopBar(
                title = stringResource(StringRes.settings_diagnostics_title),
                onBack = onBack,
                applyStatusBarInset = false,
            )

            Text(
                text = stringResource(diagnosticsIntro(isWeb)),
                style = Ember.type.meta.copy(fontSize = 14.sp),
                color = colors.ink2,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
            )

            EmberGroupCard {
                EmberSwitchRow(
                    title = stringResource(if (isWeb) StringRes.diagnostics_keep_tab_log else StringRes.diagnostics_save_logs),
                    subtitle = stringResource(if (viewState.isLoggingEnabled) StringRes.diagnostics_show_logs_on else StringRes.diagnostics_show_logs_off),
                    checked = viewState.isLoggingEnabled,
                    onCheckedChange = { enabled ->
                        intentDispatcher(DiagnosticsIntent.OnLoggingToggled(enabled))
                    },
                )
                viewState.failedToggles[AppSettingsAnalyticsEvent.SettingToggle.FileLogging]?.let { target ->
                    SettingsRetryMessage(saveError) { intentDispatcher(DiagnosticsIntent.OnLoggingToggled(target)) }
                }
                EmberRowDivider()
                EmberSwitchRow(
                    title = stringResource(StringRes.diagnostics_crashes_only),
                    subtitle = if (viewState.isLoggingEnabled) {
                        stringResource(StringRes.diagnostics_crashes_only_subtitle)
                    } else {
                        stringResource(if (isWeb) StringRes.diagnostics_crashes_only_web_disabled else StringRes.diagnostics_crashes_only_disabled)
                    },
                    checked = viewState.logCrashesOnly,
                    onCheckedChange = { enabled ->
                        intentDispatcher(DiagnosticsIntent.OnLogCrashesOnlyToggled(enabled))
                    },
                    indent = true,
                    enabled = viewState.isLoggingEnabled,
                )
                viewState.failedToggles[AppSettingsAnalyticsEvent.SettingToggle.CrashOnlyLogging]?.let { target ->
                    SettingsRetryMessage(saveError) { intentDispatcher(DiagnosticsIntent.OnLogCrashesOnlyToggled(target)) }
                }
            }

            EmberSectionHeader(text = stringResource(StringRes.diagnostics_saved_logs))

            if (!viewState.failedToReadLogs) {
                val status = if (logs == null) {
                    stringResource(StringRes.diagnostics_no_saved_logs)
                } else {
                    val size = formatByteSize(logs.sizeBytes)
                    logs.lastSavedAtMillis?.let { time ->
                        stringResource(StringRes.diagnostics_saved_when, size, dayAndTimeText(time))
                    } ?: size
                }
                Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp)) {
                    Text(
                        text = status,
                        style = Ember.type.meta.copy(fontSize = 14.sp),
                        color = colors.ink2,
                        modifier = Modifier.focusRequester(statusFocus).focusable(enabled = viewState.showLogsClearedMessage),
                    )
                    if (!viewState.isLoggingEnabled && logs != null) {
                        Text(
                            text = stringResource(StringRes.diagnostics_saved_earlier),
                            style = Ember.type.meta.copy(fontSize = 14.sp),
                            color = colors.ink2,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            EmberGroupCard {
                EmberSettingRow(
                    title = stringResource(StringRes.diagnostics_share_logs),
                    subtitle = stringResource(if (logs != null) StringRes.diagnostics_share_logs_subtitle else StringRes.diagnostics_nothing_to_share),
                    icon = Icons.Outlined.Share,
                    onClick = { intentDispatcher(DiagnosticsIntent.OnShareLogsClicked) },
                    enabled = logs != null,
                )
                if (viewState.showLogShareFailedMessage) {
                    SettingsRetryMessage(logError) { intentDispatcher(DiagnosticsIntent.OnShareLogsClicked) }
                }
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(StringRes.diagnostics_clear_logs) + "…",
                    modifier = Modifier.focusRequester(clearFocus),
                    subtitle = stringResource(if (logs != null) StringRes.diagnostics_clear_logs_subtitle else StringRes.diagnostics_nothing_to_clear),
                    icon = Icons.Outlined.Delete,
                    onClick = { intentDispatcher(DiagnosticsIntent.OnClearLogsClicked) },
                    enabled = logs != null,
                    isDestructive = true,
                )
                if (viewState.showLogsClearFailedMessage) {
                    SettingsRetryMessage(logError) { intentDispatcher(DiagnosticsIntent.OnClearLogsConfirmed) }
                }
            }
            if (viewState.showLogsClearedMessage) SettingsOutcome(stringResource(StringRes.app_settings_logs_cleared))
            if (viewState.failedToReadLogs) {
                SettingsRetryMessage(stringResource(StringRes.diagnostics_read_failed)) { intentDispatcher(DiagnosticsIntent.RefreshSavedLogs) }
            }
            if ((viewState.showNoLogsMessage || !viewState.isLoggingEnabled) && logs == null && !viewState.showLogsClearedMessage && !viewState.failedToReadLogs) {
                val reason = if (isWeb && !viewState.isLoggingEnabled) StringRes.diagnostics_tab_logging_off else noLogsMessage(viewState.isLoggingEnabled)
                SettingsOutcome(stringResource(reason))
            }

            SettingsScope(stringResource(if (isWeb) StringRes.diagnostics_log_scope_web else StringRes.diagnostics_log_scope_device))
            Spacer(modifier = Modifier.height(24.dp))
        }

    }
}
