package com.retro99.home.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.home.ui.navigation.HomeShell
import com.retro99.home.ui.navigation.HomeTab
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * QA-BUG-1096: sideways with a cutout over the rail, the rail already pads for the cutout, so the page beside it must
 * not pad for the same cutout again (the detail pane moved in by the cutout's width).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1000dp-h600dp-land-xxhdpi")
class HomeShellCutoutTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun paneLeftWithCutout(left: Int, right: Int): Float {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                    HomeShell(HomeTab.Library, {}, showBottomBar = true, showNavigationBar = true, snackbarHost = {}, miniPlayer = {}) {
                        Box(Modifier.fillMaxSize().padding(it)) {
                            Box(Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start)).size(10.dp).testTag("pane"))
                        }
                    }
                }
            }
        }
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                compose.activity.window.decorView,
                WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(left, 0, right, 0)).build(),
            )
        }
        compose.waitForIdle()
        return compose.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot.left
    }

    @Test
    fun theCutoutOverTheRailIsNotPaddedAgainBesideIt() {
        val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        assertEquals("rail 80 dp plus the cutout once", 80 * density + 126, paneLeftWithCutout(left = 126, right = 0), 1f)
    }

    @Test
    fun aCutoutOnTheFarEdgeLeavesTheStartAlone() {
        val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        assertEquals("rail 80 dp only", 80 * density, paneLeftWithCutout(left = 0, right = 126), 1f)
    }
}
