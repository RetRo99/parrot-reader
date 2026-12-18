package com.retro99.home.ui.appsettings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import com.retro99.home.ui.navigation.SettingsSection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertCountEquals
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.home.ui.navigation.HomeDestination
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatformTools
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Wide Settings panes show their actual heading and parent route. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1440dp-h900dp-mdpi")
class SettingsSubscreenTitleTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    // The section list takes BuildConfig from Koin; started by reflection as in SettingsTwoPaneLayoutTest.
    @Before
    fun provideBuildConfig() {
        val app = KoinApplication.Companion::class.java.getMethod("init")
            .invoke(KoinApplication.Companion) as KoinApplication
        KoinPlatformTools.defaultContext().startKoin(app)
        app.koin.declare<BuildConfig>(TestBuildConfig)
    }

    @After
    fun closeKoin() = stopKoin()

    private fun heading(text: String) = hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test
    fun `the reader settings page title matches the Settings row`() {
        compose.setContent {
            CompositionLocalProvider(
                LocalWebPointerLayout provides true,
                LocalWindowWidthClass provides WindowWidthClass.Expanded,
            ) {
                ParrotTheme(EmberMode.Night) {
                    SettingsSubscreen(HomeDestination.Settings, inSettingsTab = true, onSelect = {}, onBackToSection = {}) { Box {} }
                }
            }
        }
        compose.onAllNodes(heading("Display")).assertCountEquals(0)
        compose.onAllNodes(heading("Reader settings")).assertCountEquals(1)
    }

    @Test
    fun aProviderOpenedFromSourcesReturnsToSources() {
        var returned = false
        compose.setContent {
            CompositionLocalProvider(
                LocalWebPointerLayout provides true,
                LocalWindowWidthClass provides WindowWidthClass.Expanded,
            ) {
                ParrotTheme(EmberMode.Night) {
                    SettingsSubscreen(
                        HomeDestination.Hardcover, inSettingsTab = true,
                        onSelect = {}, onBackToSection = {},
                        fromSources = true, onBackToSources = { returned = true },
                    ) { Box {} }
                }
            }
        }
        compose.onNode(hasText("‹ Sync & sources")).performClick()
        assertTrue(returned)
    }

    @Test
    fun sourcesBreadcrumbTargetsTheLibrarySection() {
        var section: SettingsSection? = null
        compose.setContent {
            CompositionLocalProvider(
                LocalWebPointerLayout provides true,
                LocalWindowWidthClass provides WindowWidthClass.Expanded,
            ) {
                ParrotTheme(EmberMode.Night) {
                    SettingsSubscreen(HomeDestination.ServerManagement, inSettingsTab = true, onSelect = {}, onBackToSection = { section = it }) { Box {} }
                }
            }
        }
        compose.onNode(hasText("‹ Library & sync")).performClick()
        assertTrue(section == SettingsSection.Library)
    }

    private object TestBuildConfig : BuildConfig {
        override val isDebug = false
        override val versionName = "1.0"
        override val versionCode = 1
    }
}
