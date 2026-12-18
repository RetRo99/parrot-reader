package com.retro99.home.ui.appsettings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.retro99.analytics.api.SavedLogInfo
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.testing.captureGallery
import com.retro99.home.ui.navigation.ClearCurrentBookDialog
import com.retro99.home.ui.navigation.SettingsSection
import com.retro99.home.ui.you.IntegrationSourceRowContent
import com.retro99.home.ui.you.IntegrationSourceUi
import com.retro99.settings.ui.hardcover.HardcoverRowStatus
import com.retro99.settings.ui.hardcover.HardcoverSettingsRow
import com.retro99.settings.ui.servers.ServerManagementScreenContent
import com.retro99.settings.ui.servers.ServerManagementViewState
import com.retro99.settings.ui.sources.SourceState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SettingsGalleryTest {
    @Test
    fun settingsAppearance() = captureGallery("settings-appearance") { Section(SettingsSection.Appearance) }

    @Test
    fun settingsReading() = captureGallery("settings-reading") {
        Section(SettingsSection.Reading, AppSettingsViewState(hasCurrentlyReadingBook = true, currentBookTitle = "Middlemarch"))
    }

    @Test
    fun settingsPrivacy() = captureGallery("settings-privacy") {
        Section(SettingsSection.Privacy, AppSettingsViewState(usageDataSharing = true))
    }

    @Test
    fun settingsHelp() = captureGallery("settings-help") { Section(SettingsSection.Help) }

    @Test
    fun librarySync() = captureGallery("settings-library-sync") { Section(SettingsSection.Library) }

    @Test
    fun diagnostics() = captureGallery("180") {
        DiagnosticsScreenContent(
            DiagnosticsViewState(savedLogs = SavedLogInfo(4301, 1795786260000L)),
            onBack = {},
            intentDispatcher = IntentDispatcher {},
            showTitle = true,
        )
    }

    @Test
    fun clearLogs() = captureGallery("181") {
        DiagnosticsScreenContent(
            DiagnosticsViewState(savedLogs = SavedLogInfo(4301, 1795786260000L), showClearLogsConfirmation = true),
            onBack = {},
            intentDispatcher = IntentDispatcher {},
            showTitle = true,
        )
    }

    @Test
    fun clearCurrentBook() = captureGallery("142") { ClearCurrentBookDialog(onDismiss = {}, onClear = {}) }

    @Test
    fun sources() = captureGallery("182") {
        ServerManagementScreenContent(
            viewState = ServerManagementViewState(isLoading = false),
            intentDispatcher = IntentDispatcher {},
            failedLoginServerIds = emptySet(),
            onBack = {},
            onOpenSyncAndBackup = {},
            onSignOutOfParrotCloud = {},
            sourceRow = { key ->
                if (key == "hardcover") {
                    HardcoverSettingsRow(HardcoverRowStatus.Connected, onClick = {})
                } else {
                    val state = when (key) {
                        "cloud" -> SourceState.SignedOut
                        "readwise" -> SourceState.Connected
                        else -> SourceState.NotSetUp
                    }
                    IntegrationSourceRowContent(key, IntegrationSourceUi(state), {}, {}, {}, {})
                }
            },
        )
    }

    @Composable
    private fun Section(section: SettingsSection, state: AppSettingsViewState = AppSettingsViewState()) {
        CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Compact) {
            AppSettingsScreenContent(
                viewState = state, section = section, iosPlatform = true,
                onNavigateToReaderSettings = {}, onNavigateToDiagnostics = {}, onBack = {},
                sourcesSummary = "Parrot Cloud: Signed out · Readwise and Hardcover connected",
                intentDispatcher = IntentDispatcher {}, buildConfig = FixtureBuildConfig,
            )
        }
    }

    private object FixtureBuildConfig : BuildConfig {
        override val isDebug = false
        override val versionName = "1.0"
        override val versionCode = 1
    }
}
