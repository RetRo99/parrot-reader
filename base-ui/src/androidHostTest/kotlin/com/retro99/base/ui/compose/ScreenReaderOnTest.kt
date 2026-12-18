package com.retro99.base.ui.compose

import android.content.ComponentName
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** rememberScreenReaderOn follows TalkBack's touch exploration, also when it changes on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenReaderOnTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun followsTouchExploration() {
        val manager = shadowOf(compose.activity.getSystemService(AccessibilityManager::class.java))
        var on = true
        compose.setContent { on = rememberScreenReaderOn() }
        compose.runOnIdle { assertFalse(on) }
        compose.runOnIdle { manager.setTouchExplorationEnabled(true) }
        compose.runOnIdle { assertTrue(on) }
        compose.runOnIdle { manager.setTouchExplorationEnabled(false) }
        compose.runOnIdle { assertFalse(on) }
    }
}
