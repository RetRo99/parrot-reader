package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * QA-BUG-2700: a tester's taps in the middle and at the edges of the page did nothing while swipes still turned pages.
 * Every tap waits for the page to say whether it landed on a saved mark; that answer comes from the page's WebView and
 * must never decide whether the tap works.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderGesturesTapTest {
    @get:Rule(order = 0)
    val window = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val taps = mutableListOf<String>()

    /** Page turns made by the stand-in pager: a horizontal drag past the touch slop turns the page, as Readium's does. */
    private var pagerTurns = 0
    private var pageStampValue = 0

    /** Virtual time (the Compose test clock) at which a slow Readium turn settles; the stamp changes then. */
    private var lateTurnAtMs = Long.MAX_VALUE

    private val nothingUnderTheFinger = PagePress(onInteractive = false, selection = "", selectionAtDown = "")

    private fun page(
        pressProbe: suspend () -> PagePress? = { nothingUnderTheFinger },
        onContentTap: suspend () -> (() -> Unit)? = { null },
    ) = rule.setContent {
        var size by remember { mutableStateOf(IntSize.Zero) }
        Box(
            Modifier.size(300.dp, 600.dp).testTag("page").onSizeChanged { size = it }.readerGestures(
                containerSize = size,
                onZoomChange = {},
                onZoomEnd = {},
                onLeftTap = { taps += "left" },
                onRightTap = { taps += "right" },
                onMiddleTap = { taps += "middle" },
                onContentTap = onContentTap,
                pressProbe = pressProbe,
                pageStamp = { pageStampValue to (rule.mainClock.currentTime >= lateTurnAtMs) },
            ).pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { pagerTurns++ }) { _, _ -> } },
        )
    }

    private fun tapEachZone() {
        for ((zone, across) in listOf("left" to 0.1f, "middle" to 0.5f, "right" to 0.9f)) {
            rule.onNodeWithTag("page").performTouchInput { click(Offset(width * across, height / 2f)) }
            rule.waitUntil(timeoutMillis = 5_000) { taps.lastOrNull() == zone }
        }
    }

    @Test fun tapsInEachZoneReachTheirActionWhenThePageAnswers() {
        page()
        tapEachZone()
        assertEquals(listOf("left", "middle", "right"), taps)
    }

    @Test fun tapsInEachZoneReachTheirActionWhenThePageNeverAnswers() {
        page(onContentTap = { awaitCancellation() })
        tapEachZone()
        assertEquals(listOf("left", "middle", "right"), taps)
    }

    private val touchSlop get() = android.view.ViewConfiguration.get(rule.activity).scaledTouchSlop.toFloat()

    /** The press is held for [holdMs] in event time and on the wall clock, so either clock sees a long press. */
    private fun press(across: Float, holdMs: Long, driftPx: Float = 0f, driftMs: Long = 150, whileHeld: () -> Unit = {}) {
        val node = rule.onNodeWithTag("page")
        node.performTouchInput {
            val start = Offset(width * across, height / 2f)
            down(start)
            if (driftPx > 0f) moveTo(start + Offset(driftPx, 0f), delayMillis = driftMs)
        }
        whileHeld()
        Thread.sleep(holdMs)
        node.performTouchInput {
            advanceEventTime(holdMs)
            up()
        }
    }

    /** Suspect 2: a press held past the long-press timeout with no text selection after it is a tap, not nothing. */
    @Test fun aLongPressThatStartsNoSelectionActsAsATapInEachZone() {
        page()
        for ((zone, across) in listOf("left" to 0.1f, "middle" to 0.5f, "right" to 0.9f)) {
            for (holdMs in listOf(450L, 700L)) {
                taps.clear()
                press(across, holdMs)
                rule.waitUntil(timeoutMillis = 5_000) { taps.lastOrNull() == zone }
            }
        }
    }

    @Test fun aLongPressThatStartsATextSelectionStaysOutOfTheZones() {
        page(pressProbe = { PagePress(onInteractive = false, selection = "word", selectionAtDown = "") })
        press(0.5f, 700)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), taps)
    }

    /** Round 3, 1: a long press on a link, footnote or image belongs to it, not to the zones. */
    @Test fun aLongPressOnALinkOrImageIsNotATapInAnyZone() {
        page(pressProbe = { PagePress(onInteractive = true, selection = "", selectionAtDown = "") })
        for (across in listOf(0.1f, 0.5f, 0.9f)) press(across, 700)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), taps)
    }

    /**
     * Round 3, device: a press-and-hold on a footnote link is cancelled by the WebView, and the gesture's last event then carries the
     * time of the press down (ms=0 in the log) although 700 ms passed. The wall clock must still call it a long press.
     */
    @Test fun aLongPressWhoseEventsCarryNoTimeIsStillLongByTheWallClock() {
        page(pressProbe = { PagePress(onInteractive = true, selection = "", selectionAtDown = "") })
        val node = rule.onNodeWithTag("page")
        node.performTouchInput { down(Offset(width * 0.5f, height / 2f)) }
        Thread.sleep(700)
        node.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), taps)
    }

    /** Round 3, 2: a slow phone reports the selection late (here after 400 ms); that long press still selects and turns nothing. */
    @Test fun aSelectionThatTheSlowPageReportsLateStaysOutOfTheZones() {
        page(pressProbe = { delay(400); PagePress(onInteractive = false, selection = "word", selectionAtDown = "") })
        press(0.5f, 700)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), taps)
    }

    /** Round 3, 2: a page that does not answer in time leaves it unknown, and an unknown long press is not a tap. */
    @Test fun aLongPressWhoseSelectionAnswerNeverComesIsNotATap() {
        page(pressProbe = { awaitCancellation() })
        press(0.5f, 700)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), taps)
    }

    /** Round 3, 3: a PDF page has no WebView to ask (no selection ever reaches the reader), so its long press is not a tap. */
    @Test fun aLongPressOnAPageThatCannotBeAskedIsNotATap() {
        page(pressProbe = { null })
        press(0.5f, 700)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), taps)
    }

    /** Round 3, 2: an answer inside the bound, with nothing selected and nothing under the finger, is still the tap QA-BUG-2700 asks for. */
    @Test fun aLongPressOnBlankSpaceAnsweredInsideTheBoundActsAsATap() {
        page(pressProbe = { delay(300); nothingUnderTheFinger })
        press(0.5f, 700)
        rule.waitUntil(timeoutMillis = 5_000) { taps.lastOrNull() == "middle" }
    }

    /** Suspect 3: a short press that rolled a little past the touch slop and turned no page is still a tap. */
    @Test fun aShortPressThatDriftedPastTheSlopActsAsATap() {
        page()
        press(0.5f, 50, driftPx = touchSlop * 1.5f)
        rule.waitUntil(timeoutMillis = 5_000) { taps.lastOrNull() == "middle" }
        taps.clear()
        press(0.9f, 50, driftPx = touchSlop * 1.5f)
        rule.waitUntil(timeoutMillis = 5_000) { taps.lastOrNull() == "right" }
    }

    @Test fun aSwipeIsNotATap() {
        page()
        press(0.5f, 50, driftPx = touchSlop * 6f)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), taps)
    }

    /** Round 3, 4: a short press that drifted while the page turned is the swipe that turned it, not a tap. */
    @Test fun aDriftedPressDuringWhichThePageTurnedIsNotATap() {
        page()
        press(0.5f, 50, driftPx = touchSlop * 1.5f, whileHeld = { pageStampValue++ })
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), taps)
    }

    /** Round 3, 4: a fast short flick turns the page once and never also acts as a tap, in the middle and at the edge. */
    @Test fun aFastOnePointFiveSlopFlickTurnsThePageExactlyOnce() {
        page()
        for (across in listOf(0.5f, 0.9f, 0.1f)) {
            pagerTurns = 0
            rule.onNodeWithTag("page").performTouchInput {
                val start = Offset(width * across, height / 2f)
                down(start)
                moveTo(start + Offset(touchSlop * 1.5f, 0f), delayMillis = 30)
            }
            // Readium's turn settles shortly after the release: the stamp changes then.
            lateTurnAtMs = rule.mainClock.currentTime + 100
            rule.onNodeWithTag("page").performTouchInput { up() }
            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
            lateTurnAtMs = Long.MAX_VALUE
            assertEquals("turns at $across", 1, pagerTurns)
        }
        assertEquals(emptyList<String>(), taps)
    }

    /** Round 4, 1: a main thread that stalls 700 ms before the up is handled does not turn a quick tap on a link into a long press. */
    @Test fun aQuickTapWhoseUpIsHandledAfterAMainThreadStallStillActsAsATap() {
        page(pressProbe = { PagePress(onInteractive = true, selection = "", selectionAtDown = "") })
        val node = rule.onNodeWithTag("page")
        node.performTouchInput { down(Offset(width * 0.5f, height / 2f)) }
        Thread.sleep(700)
        node.performTouchInput { advanceEventTime(40); up() }
        rule.waitUntil(timeoutMillis = 5_000) { taps.lastOrNull() == "middle" }
    }

    /** Round 4, 2: a rolling finger that drifts 1.1 to 2 slops (8 to 16 dp) in under 50 ms and turns no page is still a tap. */
    @Test fun aRollingFingerWithUpToTwoSlopsOfJitterInUnderFiftyMsStillTaps() {
        page()
        for (slops in listOf(1.1f, 1.5f, 2f)) {
            taps.clear()
            press(0.5f, 10, driftPx = touchSlop * slops, driftMs = 30)
            rule.waitUntil(timeoutMillis = 5_000) { taps.lastOrNull() == "middle" }
        }
    }

    /** Round 4, 2: a slow drag whose page turn settles 150 ms after the release is the swipe, not also a tap. */
    @Test fun aSlowDragWhosePageTurnSettlesAfterTheReleaseIsNotATap() {
        page()
        press(0.5f, 50, driftPx = touchSlop * 1.5f, whileHeld = { lateTurnAtMs = rule.mainClock.currentTime + 150 })
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), taps)
    }
}
