package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Indication
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Spec 5: no ripples in E-ink. The custom clickable and selectable rows take their indication from [emberIndication]. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EinkIndicationTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun indicationIn(mode: EmberMode): Indication? {
        var found: Indication? = null
        compose.setContent { ParrotTheme(mode) { found = emberIndication() } }
        return found
    }

    @Test
    fun einkHasNoIndication() = assertNull(indicationIn(EmberMode.Eink))

    @Test
    fun dayAndNightKeepTheDefaultIndication() {
        assertNotNull(indicationIn(EmberMode.Day))
    }
}
