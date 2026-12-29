package com.retro99.home.ui.appsettings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.verticalScrollOnPage
import com.retro99.home.ui.navigation.HomeDestination
import org.junit.After
import org.junit.Assert.assertTrue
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

/** QA-BUG-3211: on a wide web Settings subscreen the wheel scrolls the page from anywhere, as on the other wide pages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w2000dp-h900dp-mdpi")
class SettingsPaneWheelTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideBuildConfig() {
        val app = KoinApplication.Companion::class.java.getMethod("init")
            .invoke(KoinApplication.Companion) as KoinApplication
        KoinPlatformTools.defaultContext().startKoin(app)
        app.koin.declare<BuildConfig>(TestBuildConfig)
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun `the wheel over the empty side margin scrolls a subscreen`() {
        lateinit var scroll: androidx.compose.foundation.ScrollState
        compose.setContent {
            CompositionLocalProvider(
                LocalWebPointerLayout provides true,
                LocalWindowWidthClass provides WindowWidthClass.Expanded,
            ) {
                ParrotTheme(EmberMode.Day) {
                    SettingsSubscreen(HomeDestination.Settings, inSettingsTab = true, onSelect = {}, onBackToSection = {}) {
                        scroll = rememberScrollState()
                        Box(Modifier.fillMaxSize()) {
                            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                                repeat(80) { Text("Row $it", Modifier.width(300.dp)) }
                            }
                            EmberScrollbar(scroll)
                        }
                    }
                }
            }
        }
        // The right margin: beyond the 720 dp pane.
        compose.onRoot().performMouseInput { moveTo(Offset(1900f, 400f)); scroll(120f) }
        compose.waitForIdle()
        assertTrue("the subscreen did not move: ${scroll.value}", scroll.value > 0)
    }

    @Test
    fun `a subscreen that scrolls with verticalScrollOnPage scrolls from the margin too`() {
        lateinit var scroll: androidx.compose.foundation.ScrollState
        compose.setContent {
            CompositionLocalProvider(
                LocalWebPointerLayout provides true,
                LocalWindowWidthClass provides WindowWidthClass.Expanded,
            ) {
                ParrotTheme(EmberMode.Day) {
                    SettingsSubscreen(HomeDestination.Settings, inSettingsTab = true, onSelect = {}, onBackToSection = {}) {
                        scroll = rememberScrollState()
                        Column(Modifier.fillMaxSize().verticalScrollOnPage(scroll)) {
                            repeat(80) { Text("Row $it", Modifier.width(300.dp)) }
                        }
                    }
                }
            }
        }
        compose.onRoot().performMouseInput { moveTo(Offset(1900f, 400f)); scroll(120f) }
        compose.waitForIdle()
        assertTrue("the subscreen did not move: ${scroll.value}", scroll.value > 0)
    }

    /** QA-BUG-3250: the Recap settings page (reader module) kept its own verticalScroll, so the margin wheel did nothing. */
    @Test
    @Config(sdk = [34], qualifiers = "w2000dp-h300dp-mdpi")
    fun `the wheel over the side margin scrolls the Recap settings page`() {
        val settings = object : com.retro99.reader.domain.recap.RecapSettings {
            override fun observeFeatureAvailability() = kotlinx.coroutines.flow.flowOf<Boolean?>(true)
            override fun observeSignedIn() = kotlinx.coroutines.flow.flowOf(true)
            override fun observeCloudRecapsEnabled() = kotlinx.coroutines.flow.flowOf(true)
            override fun observeConsentGiven() = kotlinx.coroutines.flow.flowOf(true)
            override suspend fun isCloudRecapsEnabled() = true
            override suspend fun setCloudRecapsEnabled(enabled: Boolean) {}
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalWebPointerLayout provides true,
                LocalWindowWidthClass provides WindowWidthClass.Expanded,
            ) {
                ParrotTheme(EmberMode.Day) {
                    SettingsSubscreen(HomeDestination.RecapSettings, inSettingsTab = true, onSelect = {}, onBackToSection = {}) {
                        com.retro99.reader.ui.recap.RecapSettingsPage(settings = settings)
                    }
                }
            }
        }
        compose.waitForIdle()
        fun position(): Float? {
            fun walk(n: androidx.compose.ui.semantics.SemanticsNode): Float? =
                n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke()
                    ?: n.children.firstNotNullOfOrNull(::walk)
            return walk(compose.onRoot().fetchSemanticsNode())
        }
        assertTrue("no scroller found", position() == 0f)
        compose.onRoot().performMouseInput { moveTo(Offset(1900f, 200f)); scroll(120f) }
        compose.waitForIdle()
        assertTrue("the page did not move: ${position()}", (position() ?: 0f) > 0f)
    }

    private object TestBuildConfig : BuildConfig {
        override val isDebug = false
        override val versionName = "1.0"
        override val versionCode = 1
    }
}
