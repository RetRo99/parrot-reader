package com.retro99.home.ui.appsettings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalColumnAlignment
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.SiteColumnAlignment
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.home.ui.navigation.SettingsSection
import org.junit.After
import org.junit.Assert.assertEquals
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

/** Web's wide Settings centres its pane in the space beside the section list (owner, 2026-11-03). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1440dp-h900dp-mdpi")
class SettingsTwoPaneLayoutTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    // The section list takes BuildConfig from Koin; started by reflection as in AppSettingsAddServerTest.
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
    fun `the pane sits centred between the section list and the column's right edge`() {
        compose.setContent {
            CompositionLocalProvider(
                LocalWebPointerLayout provides true,
                LocalWindowWidthClass provides WindowWidthClass.Expanded,
                // SiteFrame's column: 1200 plus 24 each side (mdpi, so px = dp).
                LocalColumnAlignment provides SiteColumnAlignment(1248),
            ) {
                ParrotTheme(EmberMode.Night) {
                    SettingsTwoPane(SettingsSection.Profile, title = "Profile", onSelect = {}) {
                        Box(Modifier.fillMaxWidth().height(40.dp).testTag("pane"))
                    }
                }
            }
        }
        // Column 96..1344, padded row 120..1320, list 240 + gap 40, so the 720 pane centres in 400..1320.
        val pane = compose.onNodeWithTag("pane").getUnclippedBoundsInRoot()
        assertEquals(500f, pane.left.value, 1f)
        assertEquals(1220f, pane.right.value, 1f)
    }

    private object TestBuildConfig : BuildConfig {
        override val isDebug = false
        override val versionName = "1.0"
        override val versionCode = 1
    }
}
