package com.retro99.home.ui.appsettings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.assertRowsActionable
import com.retro99.base.ui.compose.GuideSettings
import com.retro99.base.ui.compose.LocalGuideSettings
import kotlinx.coroutines.flow.MutableStateFlow
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ParrotWebsite
import com.retro99.home.ui.navigation.BrowserStorage
import com.retro99.home.ui.navigation.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Settings > Help: the same pages as the web footer, on every platform (08-settings.md P1). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppSettingsHelpTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<String>()
    private var shortcutsShown = 0
    private var diagnosticsShown = 0

    private val intents = mutableListOf<AppSettingsIntent>()

    private fun show(
        showShortcuts: (() -> Unit)? = null,
        browserStorage: BrowserStorage? = null,
        usageDataSharing: Boolean? = null,
        iosPlatform: Boolean = false,
        failedUsageDataTarget: Boolean? = null,
        guide: GuideSettings? = null,
    ) {
        val section = mutableStateOf<SettingsSection?>(null)
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides object : UriHandler {
                override fun openUri(uri: String) { opened += uri }
            }, LocalGuideSettings provides guide) {
                ParrotTheme(EmberMode.Night) {
                    AppSettingsScreenContent(
                        viewState = AppSettingsViewState(
                            usageDataSharing = usageDataSharing, hasCurrentlyReadingBook = iosPlatform,
                            failedUsageDataTarget = failedUsageDataTarget,
                        ),
                        section = section.value,
                        onSelectSection = { section.value = it },
                        iosPlatform = iosPlatform,
                        onNavigateToReaderSettings = {},
                        onNavigateToDiagnostics = { diagnosticsShown++ },
                        intentDispatcher = IntentDispatcher { intents += it },
                        buildConfig = TestBuildConfig,
                        onShowShortcuts = showShortcuts,
                        browserStorage = browserStorage,
                    )
                }
            }
        }
    }

    private fun click(text: String) = compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()

    @Test
    fun iphoneSettingsOpensOneSectionWithClearCurrentBookBehindConfirmation() {
        show(iosPlatform = true)
        compose.onNode(hasText("Diagnostics")).assertDoesNotExist()
        compose.onNode(hasText("Clear current book…")).assertDoesNotExist()
        click("Reading")
        compose.onNode(hasText("Diagnostics")).assertDoesNotExist()
        click("Clear current book…")
        compose.onNode(hasText("Clear current book?")).assertExists()
        assertEquals(emptyList<AppSettingsIntent>(), intents)
    }

    @Test
    fun phonesShowTheWebPagesAndDiagnosticsButNoShortcuts() {
        show()
        click("Help centre")
        click("Privacy policy")
        click("Terms")
        click("Diagnostics")
        assertEquals(listOf(ParrotWebsite.HELP, ParrotWebsite.PRIVACY, ParrotWebsite.TERMS), opened)
        assertEquals(1, diagnosticsShown)
        compose.onNode(hasText("Keyboard shortcuts")).assertDoesNotExist()
        compose.onNode(hasText(STORAGE_NOTE, substring = true)).assertDoesNotExist()
    }

    @Test
    fun theWebAlsoShowsItsShortcutsList() {
        show(showShortcuts = { shortcutsShown++ }, browserStorage = BrowserStorage.Persistent)
        click("Keyboard shortcuts")
        assertEquals(1, shortcutsShown)
    }

    @Test
    fun theWebSaysBooksLiveInThisBrowser() {
        show(browserStorage = BrowserStorage.Persistent)
        compose.onNode(hasText(STORAGE_NOTE, substring = true)).performScrollTo().assertExists()
        // Synced books and progress come back from Parrot Cloud: the note must not say "only".
        compose.onNode(hasText(CLOUD_EXCEPTION, substring = true)).assertExists()
        compose.onNode(hasText("in this browser only", substring = true)).assertDoesNotExist()
        compose.onNode(hasText(MAY_CLEAR, substring = true)).assertDoesNotExist()
    }

    @Test
    fun theWebWarnsWhenTheBrowserMayClearThem() {
        show(browserStorage = BrowserStorage.MayBeCleared)
        compose.onNode(hasText(STORAGE_NOTE, substring = true)).performScrollTo()
        compose.onNode(hasText(MAY_CLEAR, substring = true)).assertExists()
    }

    @Test
    fun theUsageDataSwitchSitsUnderPrivacyAndTurnsSharingOff() {
        show(usageDataSharing = true)
        compose.onNode(hasText("Privacy")).performScrollTo().assertExists()
        click(USAGE_DATA)
        assertEquals(listOf<AppSettingsIntent>(AppSettingsIntent.OnUsageDataSharingToggled(false)), intents)
    }

    @Test
    fun iphonePrivacyOwnsTheConsentSwitchAndPolicy() {
        show(usageDataSharing = true, iosPlatform = true)
        click("Privacy")
        compose.onNode(hasText("Diagnostics")).assertDoesNotExist()
        click("Privacy policy")
        click(USAGE_DATA)
        assertEquals(listOf(ParrotWebsite.PRIVACY), opened)
        assertEquals(listOf<AppSettingsIntent>(AppSettingsIntent.OnUsageDataSharingToggled(false)), intents)
    }

    @Test
    fun iphoneHelpKeepsDiagnosticsAndLeavesConsentInPrivacy() {
        show(usageDataSharing = true, iosPlatform = true)
        click("Help")
        compose.onNode(hasText(USAGE_DATA)).assertDoesNotExist()
        compose.onNode(hasText("Privacy policy")).assertDoesNotExist()
        click("Diagnostics")
        assertEquals(1, diagnosticsShown)
    }

    @Test
    fun theConsentSwitchComesBeforePolicyAndRetriesItsFailedTarget() {
        show(usageDataSharing = true, iosPlatform = true, failedUsageDataTarget = false)
        click("Privacy")
        assertBefore(USAGE_DATA, "Privacy policy")
        click("Try again")
        assertEquals(listOf<AppSettingsIntent>(AppSettingsIntent.OnUsageDataSharingToggled(false)), intents)
    }

    @Test
    fun diagnosticsComesBeforeTermsInHelp() {
        show(iosPlatform = true)
        click("Help")
        assertBefore("Help centre", "Diagnostics")
        assertBefore("Diagnostics", "Terms")
    }

    private fun assertBefore(first: String, second: String) {
        val firstBounds = compose.onNode(hasText(first) and hasClickAction()).getUnclippedBoundsInRoot()
        val secondBounds = compose.onNode(hasText(second) and hasClickAction()).getUnclippedBoundsInRoot()
        assertTrue("$first should appear above $second", firstBounds.top < secondBounds.top)
    }

    @Test
    fun noUsageDataSwitchWhereNothingIsSent() {
        show(browserStorage = BrowserStorage.Persistent)
        compose.onNode(hasText(USAGE_DATA)).assertDoesNotExist()
    }

    private object TestBuildConfig : BuildConfig {
        override val isDebug = false
        override val versionName = "1.0"
        override val versionCode = 1
    }

    private companion object {
        const val USAGE_DATA = "Share usage data and crash reports"
        const val STORAGE_NOTE = "kept in this browser"
        const val MAY_CLEAR = "when space runs low"
        const val CLOUD_EXCEPTION = "except what is also in Parrot Cloud"
    }

    private class FakeGuide(on: Boolean = true, seen: Int = 3) : GuideSettings {
        override val tipsOn = MutableStateFlow(on)
        override val seen = MutableStateFlow(seen)
        override val total = 16
        var resets = 0
        var replays = 0
        override fun setTipsOn(on: Boolean) { tipsOn.value = on }
        override fun reset() { resets++; seen.value = 0 }
        override fun replayTour() { replays++ }
    }

    @Test
    fun helpHasNoTipsRowsWhereThereIsNoGuide() {
        show()
        compose.onNode(hasText("Show tips as you go")).assertDoesNotExist()
        compose.onNode(hasText("Show all tips again")).assertDoesNotExist()
        compose.onNode(hasText("Replay the tour")).assertDoesNotExist()
    }

    // QA-BUG-2670
    @Test
    fun helpHasAReplayTheTourRowThatOpensTheTour() {
        val guide = FakeGuide()
        show(guide = guide)
        compose.onNode(hasText("Replay the tour")).performScrollTo().assertExists()
        click("Replay the tour")
        assertEquals(1, guide.replays)
        assertEquals(3, guide.seen.value)
    }

    @Test
    fun everyHelpRowCanBeActedOnAndHasAName() {
        show(guide = FakeGuide(), showShortcuts = {}, browserStorage = BrowserStorage.Persistent)
        compose.onNode(hasText("Help centre")).performScrollTo()
        compose.assertRowsActionable("help-rows")
    }

    @Test
    fun helpShowsTheTipsSwitchOnByDefaultAndTurnsItOff() {
        val guide = FakeGuide()
        show(guide = guide)
        compose.onNode(hasText("Show tips as you go")).performScrollTo().assertExists()
        click("Show tips as you go")
        assertEquals(false, guide.tipsOn.value)
    }

    @Test
    fun helpShowsHowManyTipsWereSeenAndShowsThemAllAgain() {
        val guide = FakeGuide(seen = 3)
        show(guide = guide)
        compose.onNode(hasText("3 of 16 seen")).performScrollTo().assertExists()
        click("Show all tips again")
        assertEquals(1, guide.resets)
        compose.onNode(hasText("0 of 16 seen")).assertExists()
    }
}
