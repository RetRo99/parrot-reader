package com.retro99.reader.ui.reader

import com.retro99.base.nowMillis
import com.retro99.reader.ui.navigator.NativeReaderTap
import com.retro99.reader.ui.navigator.NativeReaderTapEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** The native bridge reports taps after interop and sentence recognition. */
internal suspend fun collectNativePageTaps(
    events: Flow<NativeReaderTapEvent>,
    savedTapCheck: suspend () -> (() -> Unit)?,
    actionAt: (NativeReaderTap) -> PageTap,
    runsBarsTapAtOnce: (PageTap) -> Boolean,
    applyTap: (PageTap) -> Unit,
    rememberBars: () -> Unit,
    finishBarsTap: (undo: Boolean) -> Unit,
    nowMs: () -> Long = ::nowMillis,
    keepSentenceRepeatOnPage: (NativeReaderTap, Int) -> Unit = { _, _ -> },
): Unit = coroutineScope {
    var lastTapAtMs = 0L
    var lastRanNow = false
    var pendingTap: Job? = null

    fun cancelTap(undo: Boolean) {
        pendingTap?.cancel()
        pendingTap = null
        finishBarsTap(undo)
        lastTapAtMs = 0L
        lastRanNow = false
    }

    events.collect { event ->
        when (event) {
            is NativeReaderTapEvent.Press -> {
                val sinceLastTapMs = event.atMs - lastTapAtMs
                if (sinceLastTapMs in 0L until event.windowMs.toLong()) pendingTap?.cancel()
                if (savedTapHit(savedTapCheck)) {
                    cancelTap(undo = false)
                    return@collect
                }
                val tap = event.tap
                fun action() = actionAt(tap)
                val currentAction = action()
                when (planZoneTap(
                    detectDoubleTaps = event.windowMs > 0,
                    sinceLastTapMs = sinceLastTapMs,
                    windowMs = event.windowMs,
                    undoable = runsBarsTapAtOnce(currentAction),
                    lastRanNow = lastRanNow,
                )) {
                    ZoneTapStep.NOW -> {
                        if (lastRanNow) cancelTap(undo = false)
                        applyTap(currentAction)
                    }
                    ZoneTapStep.NOW_UNDOABLE -> {
                        lastTapAtMs = event.atMs
                        lastRanNow = true
                        rememberBars()
                        if (currentAction == PageTap.TOGGLE_BARS) {
                            val remaining = (event.atMs + event.windowMs - nowMs()).coerceIn(0L, event.windowMs.toLong())
                            keepSentenceRepeatOnPage(tap, remaining.toInt())
                        }
                        applyTap(currentAction)
                    }
                    ZoneTapStep.AFTER_WINDOW -> {
                        lastTapAtMs = event.atMs
                        lastRanNow = false
                        pendingTap?.cancel()
                        pendingTap = launch {
                            delay((event.atMs + event.windowMs - nowMs()).coerceAtLeast(0L))
                            if (!event.deferredTurnCanceled) applyTap(action())
                        }
                    }
                    ZoneTapStep.DOUBLE -> cancelTap(undo = false)
                    ZoneTapStep.DOUBLE_UNDO -> cancelTap(undo = true)
                }
            }
            is NativeReaderTapEvent.SentenceDoubleTap -> {
                cancelTap(undo = lastRanNow && event.atMs - lastTapAtMs < event.windowMs)
            }
        }
    }
}
