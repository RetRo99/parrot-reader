package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** RA-13: "Back to the voice" in every mini player, the wide web one too (round-2 check finding 11). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderMiniPlayerBackToVoiceTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val awayFromVoice = NowPlayingUi(
        isNarration = false,
        title = "Book",
        subtitle = "Chapter 2",
        miniLabel = "Chapter 2",
        stripLabel = "Chapter 2",
        progress = 0.3f,
        isPlaying = true,
        isLoading = false,
        description = "Reading aloud",
        isAwayFromVoice = true,
    )

    private fun clickBackToTheVoice() {
        var backToVoice = false
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalWebPointerLayout provides true) {
                    ReaderMiniPlayer(
                        nowPlaying = awayFromVoice,
                        onOpen = {},
                        onPlayPause = {},
                        onStop = {},
                        onBackToVoice = { backToVoice = true },
                    )
                }
            }
        }
        val control = rule.onNodeWithText("Back to the voice").assertIsDisplayed()
        // Round 4, finding 6: inside the window at every width (it was 127..185 of 320 dp by default too).
        val bounds = control.fetchSemanticsNode().boundsInRoot
        assertTrue("$bounds", rule.onRoot().fetchSemanticsNode().boundsInRoot.contains(bounds.center))
        control.performClick()
        assertTrue(backToVoice)
    }

    @Config(qualifiers = "w1280dp-h800dp")
    @Test fun wideWebMiniPlayerOffersBackToTheVoiceAtDesktopWidth() = clickBackToTheVoice()

    @Config(qualifiers = "w800dp-h1280dp")
    @Test fun wideWebMiniPlayerOffersBackToTheVoiceAtTabletWidth() = clickBackToTheVoice()

    @Test fun miniPlayerHidesItsButtonWhileTheBackToListeningPillIsUp() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderMiniPlayer(nowPlaying = awayFromVoice, onOpen = {}, onPlayPause = {}, offersBackToVoice = false)
            }
        }
        rule.onNodeWithText("Back to the voice").assertDoesNotExist()
    }
}
