package com.retro99.home.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ListDetailPanes
import com.retro99.base.ui.testing.captureWindow
import com.retro99.home.ui.appsettings.AppSettingsScreenContent
import com.retro99.home.ui.appsettings.AppSettingsViewState
import com.retro99.home.ui.navigation.HomeShell
import com.retro99.home.ui.navigation.HomeTab
import com.retro99.home.ui.navigation.ListDetail
import com.retro99.home.ui.you.YouScreen
import com.retro99.user.api.UserProfile
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A10: You beside Settings in the side panel, at the sizes that have two panes (840 dp and up), Night. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HomeListDetailScreenshotTest {
    @Test
    fun tabletSideways() = panels("tabletLand", "w1280dp-h800dp-land-xhdpi")

    @Test
    fun bigPhoneSideways() = panels("phoneLandBig", "w891dp-h411dp-land-xxhdpi")

    @Test
    fun desktop() = panels("desktopPanels", "w1440dp-h900dp-land-mdpi")

    private fun panels(width: String, qualifiers: String) =
        captureWindow("HomeYouSettingsPanels", width, qualifiers, EmberMode.Night, page = false) {
            val profile = UserProfile(id = "default", name = "Default", createdAt = 0L)
            HomeShell(
                currentTab = HomeTab.You,
                onTabSelected = {},
                showBottomBar = true,
                showNavigationBar = true,
                snackbarHost = {},
                miniPlayer = {},
            ) { padding ->
                ListDetailPanes(
                    list = {
                        YouScreen(
                            onOpenStatistics = {}, onOpenSettings = {},
                            accountStatus = "Signed out",
                            sourcesSummary = "Parrot Cloud: Signed out · Nothing else connected",
                        )
                    },
                    page = { Settings(profile) },
                    selection = ListDetail.YOU_SETTINGS,
                    modifier = Modifier.padding(padding),
                )
            }
        }

    @Composable
    private fun Settings(profile: UserProfile) = AppSettingsScreenContent(
        viewState = AppSettingsViewState(userProfiles = listOf(profile), activeProfile = profile, usageDataSharing = true),
        onNavigateToReaderSettings = {},
        onNavigateToDiagnostics = {},
        intentDispatcher = IntentDispatcher {},
        buildConfig = object : BuildConfig {
            override val isDebug = false
            override val versionName = "1.0"
            override val versionCode = 1
        },
        onBack = {},
    )
}
