package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-0718: the listening sheet's seek bar and the audiobook slider are outlined on E-ink, like the reader's scrubber. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EinkAwareSliderTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(mode: EmberMode) = rule.setContent {
        ParrotTheme(mode) { EinkAwareSlider(0.3f, {}, {}) }
    }

    @Test fun onEinkTheSeekBarTrackIsOutlinedNotSolid() {
        show(EmberMode.Eink)
        rule.onNodeWithTag("scrubber-track-outline", useUnmergedTree = true).assertExists()
    }

    @Test fun inDayTheSeekBarKeepsTheNormalTrack() {
        show(EmberMode.Day)
        rule.onNodeWithTag("scrubber-track-outline", useUnmergedTree = true).assertDoesNotExist()
    }
}
