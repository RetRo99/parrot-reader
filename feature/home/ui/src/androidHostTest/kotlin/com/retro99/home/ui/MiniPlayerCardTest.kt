package com.retro99.home.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import com.retro99.base.ui.compose.LocalColumnAlignment
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.home.ui.navigation.HomeShell
import com.retro99.home.ui.navigation.HomeTab
import com.retro99.home.ui.navigation.MiniPlayer
import com.retro99.reader.ui.playback.NowPlayingInfo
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
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-2315: the mini player is a card 20 dp in from each side and 12 dp above the nav bar, with the shelf's cover. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w480dp-h800dp-xhdpi")
class MiniPlayerCardTest {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(playing: Boolean = true, kind: BookType = BookType.AUDIOBOOK, hostWidth: Dp = 400.dp) = compose.setContent {
        ParrotTheme(EmberMode.Night) {
            Box(Modifier.width(hostWidth)) {
                MiniPlayer(NowPlayingInfo("local", "p", kind, "Pride and Prejudice", null), playing, {}, {}, {})
            }
        }
    }

    private fun dp(v: Float) = v * RuntimeEnvironment.getApplication().resources.displayMetrics.density

    @Test fun theCardIsTwentyDpInFromEachSide() {
        show()
        // The tagged node sits inside the outer padding, so its bounds are the card itself.
        val card = compose.onNodeWithTag("mini-player-card").fetchSemanticsNode().boundsInRoot
        assertEquals(dp(20f), card.left, 0.5f)
        assertEquals(dp(380f), card.right, 0.5f)
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun audiobookCardIsCenteredAtItsMaximumWidth() {
        show(hostWidth = 800.dp)
        val card = compose.onNodeWithTag("mini-player-card").fetchSemanticsNode().boundsInRoot
        assertEquals(dp(640f), card.width, 0.5f)
        assertEquals(dp(80f), card.left, 0.5f)
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun wideShellCentersTheCardEvenWhenThePageColumnIsStartAligned() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(
                    LocalColumnAlignment provides Alignment.Start,
                    LocalWindowWidthClass provides WindowWidthClass.Expanded,
                ) {
                    Box(Modifier.width(800.dp)) {
                        HomeShell(HomeTab.Library, {}, true, true, snackbarHost = {}, miniPlayer = {
                            MiniPlayer(NowPlayingInfo("local", "book", BookType.AUDIOBOOK, "Book", null), false, {}, {}, {})
                        }, showRail = false) {}
                    }
                }
            }
        }
        val card = compose.onNodeWithTag("mini-player-card").fetchSemanticsNode().boundsInRoot
        assertEquals(dp(400f), card.center.x, 0.5f)
    }

    @Test fun theCardStandsTwelveDpAboveTheNavigationBar() {
        show()
        val card = compose.onNodeWithTag("mini-player-card").fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(dp(12f), root.bottom - card.bottom, 0.5f)
    }

    @Test fun aBookWithoutACoverDrawsInitialsNotABlank() {
        show()
        val image = compose.onNodeWithTag("mini-player-cover", useUnmergedTree = true).captureToImage()
        val pixels = IntArray(image.width * image.height).also { image.readPixels(it) }
        assertTrue("the cover box is one flat colour", pixels.toSet().size > 1)
    }
    @Test fun playingAudiobookCannotBeDismissedFromTheCard() {
        show()
        compose.onNodeWithContentDescription("Stop and hide player").assertDoesNotExist()
    }

    @Test fun pausedAudiobookCanBeDismissedFromTheCard() {
        show(playing = false)
        compose.onNodeWithContentDescription("Stop and hide player").assertExists()
    }

    @Test fun signedOffReadingCardKeepsItsStopAction() {
        show(kind = BookType.EBOOK)
        compose.onNodeWithContentDescription("Stop playback").assertExists()
    }

}
