package com.retro99.onboarding.ui

import com.retro99.base.ui.compose.CoachMark
import com.retro99.base.ui.compose.HintLine
import com.retro99.base.ui.testing.assertFitsScreen
import com.retro99.base.ui.testing.assertFitsScreenInEveryMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val LONG = "Already keep books on a server? Connect Storyteller, Audiobookshelf, an OPDS catalogue and more, and read them here."

/** The two tip components stay on a phone screen in every mode, also at large text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GuideContentFitsTest {
    @Test
    fun theCoachMarkFitsInEveryModeAndAtLargeText() {
        val mark = @androidx.compose.runtime.Composable {
            CoachMark(LONG, "Tip", "Got it", "Turn off tips", "Dismiss tip", {}, {}, {}, {})
        }
        assertFitsScreenInEveryMode(content = mark)
        assertFitsScreen(fontScale = 1.3f, content = mark)
    }

    @Test
    fun theHintLineFitsInEveryModeAndAtLargeText() {
        val hint = @androidx.compose.runtime.Composable { HintLine(LONG, "Dismiss tip", {}, {}) }
        assertFitsScreenInEveryMode(content = hint)
        assertFitsScreen(fontScale = 1.3f, content = hint)
    }
}
