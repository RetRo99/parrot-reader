package com.retro99.onboarding.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.onNodeWithTag
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.StepId
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * own-book-r1 (QA-BUG-2903): the play row of a sample card sits inside the card with at least 12 dp under it. On the owner's Xiaomi the
 * Listen pill's bottom outline was on the card's rounded bottom edge. Welcome (step 1), Voice (step 3) and Ready (step 5), every size.
 */
abstract class PlayRowMarginBase : ListenComposeBase() {
    @Before
    fun provideAnalytics() { startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) } }

    @After
    fun closeKoin() = stopKoin()

    private fun assertPillInsideCard(step: StepId, cardTag: String) {
        val c = testController().also { it.go(step) }
        compose.setContent {
            ParrotTheme(EmberMode.Day) { OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, listenPlayer = { fake }) }
        }
        settle()
        fun rect(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
        val card = rect(cardTag)
        val pill = rect("listen-play")
        val d = compose.density.density
        assertTrue("$step: the play control $pill is not inside the card $cardTag $card", pill.left >= card.left && pill.right <= card.right && pill.top >= card.top)
        val margin = (card.bottom - pill.bottom) / d
        assertTrue("$step: ${margin}dp between the play control and the card's bottom edge, 12 needed", margin >= 12f - 0.01f)
    }

    @Test fun welcomePlayControlHasRoomUnderIt() = assertPillInsideCard(StepId.Welcome, "sample-card")
    @Test fun voicePlayRowHasRoomUnderIt() = assertPillInsideCard(StepId.Voice, "read-along-card")
    @Test fun readyPlayRowHasRoomUnderIt() = assertPillInsideCard(StepId.Done, "book-card")
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-port-xxhdpi")
class PlayRowMargin390x844ComposeTest : PlayRowMarginBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class PlayRowMargin360x640ComposeTest : PlayRowMarginBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi", fontScale = 1.3f)
class PlayRowMargin360x640Font13ComposeTest : PlayRowMarginBase()

/** The owner's Xiaomi: 1280x2772 at about 3.5x is 366 dp by 792 dp. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w366dp-h792dp-port-560dpi")
class PlayRowMarginXiaomiComposeTest : PlayRowMarginBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class PlayRowMargin411x891ComposeTest : PlayRowMarginBase()
