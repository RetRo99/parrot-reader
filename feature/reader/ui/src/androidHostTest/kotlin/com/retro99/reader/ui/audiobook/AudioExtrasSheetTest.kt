package com.retro99.reader.ui.audiobook

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.ui.playback.AudioExtras
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The audio options: a control a platform cannot do is not shown, and each press says what changed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioExtrasSheetTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val changes = mutableListOf<AudioExtras>()

    private fun show(extras: AudioExtras, canSkipSilence: Boolean, canBoostVolume: Boolean) = rule.setContent {
        ParrotTheme(EmberMode.Day) {
            AudioExtrasSheetContent(extras, canSkipSilence, canBoostVolume, onChange = { changes += it })
        }
    }

    @Test
    fun `android shows all three controls`() {
        show(AudioExtras(), canSkipSilence = true, canBoostVolume = true)
        rule.onNodeWithText("Skip silence").assertExists()
        rule.onNodeWithText("Smart rewind").assertExists()
        rule.onNodeWithText("+3 dB").assertExists()
        rule.onNodeWithText("+6 dB").assertExists()
    }

    @Test
    fun `where the player cannot do them only smart rewind is shown`() {
        show(AudioExtras(), canSkipSilence = false, canBoostVolume = false)
        rule.onNodeWithText("Smart rewind").assertExists()
        rule.onNodeWithText("Skip silence").assertDoesNotExist()
        rule.onNodeWithText("Volume boost", ignoreCase = true).assertDoesNotExist()
        rule.onNodeWithText("+3 dB").assertDoesNotExist()
    }

    @Test
    fun `each press changes only its own setting`() {
        show(AudioExtras(volumeBoostDb = 3), canSkipSilence = true, canBoostVolume = true)
        rule.onNodeWithText("Skip silence").performClick()
        rule.onNodeWithText("Smart rewind").performClick()
        rule.onNodeWithText("+6 dB").performClick()
        rule.onNodeWithText("Off").performClick()
        assertEquals(
            listOf(
                AudioExtras(skipSilence = true, volumeBoostDb = 3),
                AudioExtras(smartRewind = true, volumeBoostDb = 3),
                AudioExtras(volumeBoostDb = 6),
                AudioExtras(volumeBoostDb = 0),
            ),
            changes,
        )
    }
}
