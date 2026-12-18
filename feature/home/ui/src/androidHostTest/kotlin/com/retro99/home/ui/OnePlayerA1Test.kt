package com.retro99.home.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import com.retro99.analytics.api.Analytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import com.retro99.home.ui.navigation.MiniPlayer
import com.retro99.reader.ui.playback.NowPlayingInfo
import org.junit.After
import org.junit.Assert.assertEquals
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

/** A1: every book kind keeps the reader dock's primary controls and order. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnePlayerA1Test {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    @Before fun analytics() {
        val app = KoinApplication.Companion::class.java.getMethod("init").invoke(KoinApplication.Companion) as KoinApplication
        KoinPlatformTools.defaultContext().startKoin(app)
        app.koin.declare<Analytics>(com.retro99.analytics.testing.RecordingAnalytics())
    }
    @After fun close() = stopKoin()

    private fun player(type: BookType, playing: Boolean) {
        var plays = 0
        var opens = 0
        var stops = 0
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                MiniPlayer(NowPlayingInfo("local", "book", type, "Book", null), playing,
                    { plays++ }, { opens++ }, { stops++ })
            }
        }
        val audiobook = type == BookType.AUDIOBOOK
        val openLabel = "Listening controls for Book"
        val transport = if (playing) "Pause" else "Play"
        val stop = when {
            !audiobook -> "Stop playback"
            !playing -> "Stop and hide player"
            else -> null
        }
        val buttons = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes()
        val labels = buttons.map { it.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull() }
        assertEquals(if (audiobook) listOfNotNull(openLabel, transport, stop) else listOfNotNull(transport, openLabel, stop), labels)
        val title = compose.onNodeWithText("Book").fetchSemanticsNode().boundsInRoot
        if (audiobook) assertTrue(title.left < buttons[1].boundsInRoot.left)
        else {
            assertTrue(buttons[0].boundsInRoot.left < title.left)
            assertTrue(title.left >= buttons[1].boundsInRoot.left)
        }
        compose.onNodeWithTag("mini-player-cover", useUnmergedTree = true).assertExists()
        assertEquals(1, compose.onAllNodes(SemanticsMatcher("open purpose") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == openLabel ||
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(openLabel) == true
        }).fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription(if (playing) "Pause" else "Play").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithContentDescription(openLabel).performSemanticsAction(SemanticsActions.OnClick) { it() }
        assertEquals(1, plays)
        assertEquals(1, opens)
        compose.onNodeWithText("Book").performSemanticsAction(SemanticsActions.OnClick) { it() }
        assertEquals(2, opens)
        if (stop != null) {
            compose.onNodeWithContentDescription(stop).performSemanticsAction(SemanticsActions.OnClick) { it() }
            assertEquals(1, stops)
        } else assertEquals(0, stops)
    }
    @Test fun readAloudPlaying() = player(BookType.EBOOK, true)
    @Test fun readAloudPaused() = player(BookType.EBOOK, false)
    @Test fun narrationPlaying() = player(BookType.READALOUD, true)
    @Test fun narrationPaused() = player(BookType.READALOUD, false)
    @Test fun audiobookPlaying() = player(BookType.AUDIOBOOK, true)
    @Test fun audiobookPaused() = player(BookType.AUDIOBOOK, false)

    @Test fun noSessionHasNoControls() {
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                com.retro99.home.ui.navigation.AnimatedMiniPlayer(true, null, false, {}, {}, {})
            }
        }
        assertEquals(0, compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
    }
}
