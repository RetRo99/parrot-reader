package com.retro99.home.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.Shot
import com.retro99.base.ui.testing.captureGallery
import com.retro99.base.ui.testing.captureWindow
import com.retro99.books.domain.model.BookType
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.home.ui.appsettings.AppSettingsScreenContent
import com.retro99.home.ui.appsettings.AppSettingsViewState
import com.retro99.home.ui.navigation.AnimatedMiniPlayer
import com.retro99.home.ui.navigation.HomeShell
import com.retro99.home.ui.navigation.HomeTab
import com.retro99.home.ui.you.YouScreen
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.user.api.UserProfile
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.koin.core.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatformTools
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The home shell (tab bar) and Settings as they are today (plan 3c, screens 1 and 5). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HomeScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }
    }

    /** HomeNavigation's shell (bar or rail), with an empty tab behind it. */
    @Test
    fun homeShell() = shot.capture("HomeShell", page = false) { sampleShell(miniPlayer = {}) }

    /** The You tab's page: Statistics and Settings open from it. */
    @Test
    fun you() = shot.capture("You", page = false) { YouScreen(
        onOpenStatistics = {}, onOpenSettings = {},
        accountStatus = "Signed out",
        sourcesSummary = "Parrot Cloud: Signed out · Nothing else connected",
    ) }

    @Test
    // page = false: with a mouse, web shows Settings in its two-pane layout (SettingsTwoPane.kt, siteColumn), which needs the app's Koin.
    fun settings() = shot.capture("Settings", page = false) {
        val profile = UserProfile(id = "default", name = "Default", createdAt = 0L)
        AppSettingsScreenContent(
            viewState = AppSettingsViewState(userProfiles = listOf(profile), activeProfile = profile, usageDataSharing = true),
            onNavigateToReaderSettings = {},
            onNavigateToDiagnostics = {},
            intentDispatcher = IntentDispatcher {},
            buildConfig = SampleBuildConfig,
            onBack = {}, // a page inside You
        )
    }

    /** Three profiles: Add and Edit both visible, avatars not under Edit (profile-row-edit-overlap). */
    @Test
    // page = false: with a mouse, web shows Settings in its two-pane layout (SettingsTwoPane.kt, siteColumn), which needs the app's Koin.
    fun settingsThreeProfiles() = shot.capture("SettingsThreeProfiles", page = false) {
        val profiles = listOf("Default", "Anna", "Marko").map { UserProfile(id = it, name = it, createdAt = 0L) }
        AppSettingsScreenContent(
            viewState = AppSettingsViewState(userProfiles = profiles, activeProfile = profiles.first(), usageDataSharing = true),
            onNavigateToReaderSettings = {},
            onNavigateToDiagnostics = {},
            intentDispatcher = IntentDispatcher {},
            buildConfig = SampleBuildConfig,
            onBack = {}, // a page inside You
        )
    }
}

/** Settings on a narrow phone (Fold 3 outer screen): the first avatar shows whole, nothing over it (profile-row-narrow). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HomeNarrowScreenshotTest {
    @Test
    fun settingsNarrowOneProfile() = narrowSettings("SettingsNarrowOneProfile", listOf("Default"))

    @Test
    fun settingsNarrowThreeProfiles() = narrowSettings("SettingsNarrowThreeProfiles", listOf("Default", "Anna", "Marko"))

    // The Galaxy Z Fold 3 outer screen.
    private fun narrowSettings(screen: String, names: List<String>) =
        captureWindow(screen, "narrow", "w320dp-h872dp-port-xxhdpi", EmberMode.Night) {
            val profiles = names.map { UserProfile(id = it, name = it, createdAt = 0L) }
            AppSettingsScreenContent(
                viewState = AppSettingsViewState(userProfiles = profiles, activeProfile = profiles.first(), usageDataSharing = true),
                onNavigateToReaderSettings = {},
                onNavigateToDiagnostics = {},
                intentDispatcher = IntentDispatcher {},
                buildConfig = SampleBuildConfig,
                onBack = {},
            )
        }
}

/** The home shell with the mini player showing, phone upright and desktop, Night. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HomePlayerScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneNight, Shot.DesktopNight).map { arrayOf<Any>(it) }
    }

    // The mini player's cover (CoilImage) asks Koin for Analytics. startKoin, koinApplication
    // and KoinApplication.init in this module make the Koin compiler plugin check the module's
    // whole graph at compile time, which a test cannot satisfy; so Koin is started by reflection.
    @Before
    fun provideAnalytics() {
        val app = KoinApplication.Companion::class.java.getMethod("init")
            .invoke(KoinApplication.Companion) as KoinApplication
        KoinPlatformTools.defaultContext().startKoin(app)
        app.koin.declare<Analytics>(RecordingAnalytics())
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun homeShellPlayer() = shot.capture("HomeShellPlayer", page = false) {
        samplePlayerShell(SampleNowPlaying)
    }

    @Test
    fun libraryListeningMiniPlayer() {
        assumeTrue(shot == Shot.PhoneNight)
        captureGallery("library-listening-mini-player") {
            samplePlayerShell(SampleNowPlaying.copy(bookType = BookType.EBOOK))
        }
    }

    @Composable
    private fun samplePlayerShell(info: NowPlayingInfo) = sampleShell(miniPlayer = {
        AnimatedMiniPlayer(
            visible = true,
            nowPlayingInfo = info,
            isPlaying = false,
            onPlayPauseClick = {},
            onStopClick = {},
            onPlayerClick = {},
        )
    })
}

@Composable
private fun sampleShell(miniPlayer: @Composable () -> Unit) = HomeShell(
    currentTab = HomeTab.Library,
    onTabSelected = {},
    showBottomBar = true,
    showNavigationBar = true,
    snackbarHost = {},
    miniPlayer = miniPlayer,
) { padding ->
    Box(Modifier.padding(padding).fillMaxSize().background(Ember.colors.bg))
}

private object SampleBuildConfig : BuildConfig {
    override val isDebug = false
    override val versionName = "1.0"
    override val versionCode = 1
}

private val SampleNowPlaying = NowPlayingInfo(
    serverId = "local",
    bookUuid = "pride-and-prejudice",
    bookType = BookType.AUDIOBOOK,
    bookTitle = "Pride and Prejudice",
    coverUrl = null,
)
