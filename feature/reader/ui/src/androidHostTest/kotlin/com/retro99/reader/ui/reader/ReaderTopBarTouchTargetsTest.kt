package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** dfix-audit-held-2 (audit LOW): the wide reader's icon buttons are 48dp touch targets, not 44dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderTopBarTouchTargetsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun assert48(description: String) =
        rule.onNodeWithContentDescription(description).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)

    @Config(qualifiers = "w1280dp-h800dp")
    @Test fun theWideTopBarsPenBookmarkAndFullScreenAre48dp() {
        var pen = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderWideTopBar(
                    bookTitle = "Emma", chapterTitle = "Chapter 1", isBookmarked = false,
                    onBack = {}, onBookmark = {}, onContents = {}, onSearch = {}, onListen = {},
                    onDisplay = {}, onFullScreen = {}, onPen = { pen++ },
                )
            }
        }
        for (name in listOf("Draw on pages", "Bookmark this page", "Full screen")) assert48(name)
        rule.onNodeWithContentDescription("Draw on pages").performClick()
        assertEquals(1, pen)
    }

    @Config(qualifiers = "w800dp-h800dp")
    @Test fun theNarrowTopBarsIconPillsAre48dp() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderWideTopBar(
                    bookTitle = "Emma", chapterTitle = "Chapter 1", isBookmarked = false,
                    onBack = {}, onBookmark = {}, onContents = {}, onSearch = {}, onListen = {},
                    onDisplay = {}, onFullScreen = {},
                )
            }
        }
        for (name in listOf("Search", "Listen")) assert48(name)
    }

    @Config(qualifiers = "w1280dp-h800dp")
    @Test fun theWebListenBarsPreviousPlayNextAndStopAre48dp() {
        var played = 0
        val playing = NowPlayingUi(
            isNarration = false, title = "Book", subtitle = "Chapter 2", miniLabel = "Chapter 2", stripLabel = "Chapter 2",
            progress = 0.3f, isPlaying = true, isLoading = false, description = "Reading aloud",
        )
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                WebListenBar(playing, Ember.colors, {}, { played++ }, {}, {}, {}, {}, {})
            }
        }
        for (name in listOf("Previous sentence", "Pause", "Next sentence", "Stop listening")) assert48(name)
        rule.onNodeWithContentDescription("Pause").performClick()
        assertEquals(1, played)
    }
}
