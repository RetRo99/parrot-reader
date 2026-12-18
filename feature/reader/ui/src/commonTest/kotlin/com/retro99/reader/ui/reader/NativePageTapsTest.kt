package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.NativeReaderTap
import com.retro99.reader.ui.navigator.NativeReaderTapEvent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class NativePageTapsTest {
    private fun TestScope.collectSideTaps(taps: MutableSharedFlow<NativeReaderTapEvent>): List<PageTap> {
        val actions = mutableListOf<PageTap>()
        var checks = 0
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            collectNativePageTaps(
                events = taps,
                savedTapCheck = {
                    if (++checks == 2) delay(100)
                    null
                },
                actionAt = { if (it.mouse) PageTap.NONE else PageTap.RIGHT_ACTION },
                runsBarsTapAtOnce = { false },
                applyTap = { if (it != PageTap.NONE) actions.add(it) },
                rememberBars = {},
                finishBarsTap = {},
                nowMs = { 1_000L + testScheduler.currentTime },
            )
        }
        return actions
    }

    @Test
    fun `a page that never answers the saved-tap check does not stop the next tap`() = runTest {
        val taps = MutableSharedFlow<NativeReaderTapEvent>(extraBufferCapacity = 16)
        val actions = mutableListOf<PageTap>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            collectNativePageTaps(
                events = taps,
                savedTapCheck = { awaitCancellation() },
                actionAt = { PageTap.RIGHT_ACTION },
                runsBarsTapAtOnce = { false },
                applyTap = { actions.add(it) },
                rememberBars = {},
                finishBarsTap = {},
                nowMs = { 1_000L + testScheduler.currentTime },
            )
        }
        taps.emit(NativeReaderTapEvent.Press(NativeReaderTap(0.9, 0.5), atMs = 1_000L, windowMs = 0))
        runCurrent()
        advanceTimeBy(SAVED_TAP_CHECK_MS + 10)
        assertEquals(listOf(PageTap.RIGHT_ACTION), actions)
    }

    @Test
    fun `a second touch stops a delayed turn while saved content is checked`() = runTest {
        val taps = MutableSharedFlow<NativeReaderTapEvent>()
        val actions = collectSideTaps(taps)
        val right = NativeReaderTap(0.9, 0.5)

        taps.emit(NativeReaderTapEvent.Press(right, atMs = 1_000L, windowMs = 300))
        runCurrent()
        advanceTimeBy(250)
        taps.emit(NativeReaderTapEvent.Press(right, atMs = 1_250L, windowMs = 300))
        runCurrent()
        advanceTimeBy(60)
        assertEquals(emptyList(), actions)
        advanceTimeBy(100)
        assertEquals(emptyList(), actions)
    }

    @Test
    fun `native sentence recognition suppresses a turn while the collector is busy`() = runTest {
        val taps = MutableSharedFlow<NativeReaderTapEvent>(extraBufferCapacity = 16)
        val actions = collectSideTaps(taps)
        val press = NativeReaderTapEvent.Press(NativeReaderTap(0.9, 0.5), atMs = 1_000L, windowMs = 300)
        taps.emit(press)
        runCurrent()
        advanceTimeBy(250)
        taps.emit(NativeReaderTapEvent.Press(NativeReaderTap(0.5, 0.5, mouse = true), atMs = 1_250L, windowMs = 0))
        runCurrent()
        advanceTimeBy(20)

        press.cancelDeferredTurnIfFollowedBy(followedAtMs = 1_270L, windowMs = 300)
        taps.emit(NativeReaderTapEvent.SentenceDoubleTap(atMs = 1_270L, windowMs = 300))
        advanceTimeBy(40)
        assertEquals(emptyList(), actions)
        advanceTimeBy(100)
        assertEquals(emptyList(), actions)
    }

    @Test
    fun `a mouse click breaks a reversible finger tap sequence`() = runTest {
        val taps = MutableSharedFlow<NativeReaderTapEvent>()
        val actions = mutableListOf<PageTap>()
        var undone = 0
        val center = NativeReaderTap(0.5, 0.5)
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            collectNativePageTaps(
                events = taps,
                savedTapCheck = { null },
                actionAt = { PageTap.TOGGLE_BARS },
                runsBarsTapAtOnce = { true },
                applyTap = { actions.add(it) },
                rememberBars = {},
                finishBarsTap = { if (it) undone++ },
                nowMs = { 1_000L + testScheduler.currentTime },
            )
        }

        taps.emit(NativeReaderTapEvent.Press(center, atMs = 1_000L, windowMs = 800))
        advanceTimeBy(400)
        taps.emit(NativeReaderTapEvent.Press(center.copy(mouse = true), atMs = 1_400L, windowMs = 0))
        advanceTimeBy(300)
        taps.emit(NativeReaderTapEvent.Press(center, atMs = 1_700L, windowMs = 800))
        runCurrent()

        assertEquals(List(3) { PageTap.TOGGLE_BARS }, actions)
        assertEquals(0, undone)
    }

    @Test
    fun `a mouse click leaves a pending side turn in place`() = runTest {
        val taps = MutableSharedFlow<NativeReaderTapEvent>()
        val actions = collectSideTaps(taps)
        taps.emit(NativeReaderTapEvent.Press(NativeReaderTap(0.9, 0.5), atMs = 1_000L, windowMs = 300))
        runCurrent()
        advanceTimeBy(100)
        taps.emit(NativeReaderTapEvent.Press(NativeReaderTap(0.5, 0.5, mouse = true), atMs = 1_100L, windowMs = 0))
        advanceTimeBy(201)
        assertEquals(listOf(PageTap.RIGHT_ACTION), actions)
    }
}
