package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.Shot
import com.retro99.base.ui.testing.captureWindow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The A+ drag label (QA-BUG-3385): the bubble mid-book, with the audio line, at both ends, the Back chip and the E-ink card. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScrubberDragScreenshotTest {
    private val mid = ScrubBubbleText(ScrubDestination("Chapter XXIII", "Book Eleven: 1812", 66), null)
    private val audio = ScrubBubbleText(ScrubDestination("Chapter 12", null, 42), "4 h 12 min in · 6 h 40 min left")
    private val start = ScrubBubbleText(ScrubDestination("Chapter 1", null, 0), null)
    private val end = ScrubBubbleText(ScrubDestination("Epilogue", null, 100), null)

    @Composable private fun bubble(t: ScrubBubbleText, caret: Float) =
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp)) { ScrubBubble(t, caret) }

    @Test fun midDay() = Shot.PhoneDay.capture("ScrubBubbleMid") { bubble(mid, 300f) }

    @Test fun midNight() = Shot.PhoneNight.capture("ScrubBubbleMid") { bubble(mid, 300f) }

    @Test fun audioDay() = Shot.PhoneDay.capture("ScrubBubbleAudio") { bubble(audio, 200f) }

    @Test fun startDay() = Shot.PhoneDay.capture("ScrubBubbleStart") { bubble(start, 20f) }

    @Test fun endDay() = Shot.PhoneDay.capture("ScrubBubbleEnd") { bubble(end, 600f) }

    /** Read-aloud mid-drag: the bubble body 16dp above the player card, the caret tip 8dp above it, the card fully visible. */
    @Test fun aboveThePlayerDay() = Shot.PhoneDay.capture("ScrubBubbleAbovePlayer") {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
            ScrubBubble(audio, 200f)
            androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 8.dp))
            ListenDock(
                ListenDockUi(ListenLine(ListenState.PLAYING, "Chapter 74", "Playing · Built-in voice"), isPlaying = true, isLoading = false, progress = 0.4f, playLabel = "Pause"),
                isEink = false, onPlay = {}, onOpen = {}, onFix = {},
            )
        }
    }

    @Test fun einkCard() = captureWindow("ScrubDestinationCard", "phone", "en-w411dp-h891dp-port-xxhdpi", EmberMode.Eink) {
        Box(Modifier.padding(16.dp)) {
            EinkDestinationCard(mid, canStepBack = true, canStepOn = true, onStep = {}, onGo = {}, onCancel = {})
        }
    }
}
