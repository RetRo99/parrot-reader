package com.retro99.reader.ui.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntSize
import com.retro99.base.nowMillis
import com.retro99.reader.domain.model.ReaderSettingsDomainModel.Companion.DEFAULT_DOUBLE_TAP_TIMEOUT_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * Modifier that handles common reader gestures:
 * - Pinch-to-zoom with relative scale factor
 * - Tap in left third of screen (e.g., previous page)
 * - Tap in right third of screen (e.g., next page)
 * - Tap in middle third of screen (e.g., toggle controls)
 * - Double-tap detection (when detectDoubleTaps is true)
 * - A long press is a tap only when the page, asked within a bound ([pressProbe]), says it is on no link, footnote or image and
 *   started no text selection: the hold belongs to the native content otherwise, and an unknown answer is no tap (QA-BUG-2700).
 *   iOS reports taps natively and never gets here.
 * - A press that drifted up to two touch slops is a tap unless the page turns within a moment of the release ([pageStamp]).
 *
 * @param containerSize The size of the container for calculating tap regions
 * @param detectDoubleTaps If true, waits doubleTapTimeoutMs before firing single taps
 *                         to detect double-taps. If false, taps fire immediately.
 * @param doubleTapTimeoutMs Timeout in milliseconds to wait for a second tap before treating as single tap.
 *                           Only used when detectDoubleTaps is true.
 * @param tapNavigationEnabled If false, left/right taps are disabled (middle tap still works)
 * @param tapZonesEnabled If false, all tap zones (left/right/middle) are disabled because the
 *                        platform reports content taps natively; on iOS Compose only observes
 *                        the first ~150 ms of interop touches and would misfire on long presses
 * @param onZoomChange Callback during zoom gesture with relative scale (1.0 = no change)
 * @param onZoomEnd Callback when zoom gesture ends with final relative scale
 * @param onLeftTap Callback when user taps left third of screen (only called if tapNavigationEnabled)
 * @param onRightTap Callback when user taps right third of screen (only called if tapNavigationEnabled)
 * @param onMiddleTap Callback when user taps middle third of screen
 * @param onDoubleTap Callback when user double-taps (only called when detectDoubleTaps is true)
 * @param tapOnlyMovesBars Whether a tap at this fraction of the width only shows or hides the bars. Such a tap runs at
 *                         once even while double taps are told apart, and [onUndoBarsTap] takes it back if a second tap
 *                         follows (QA-BUG-0891); a page turn still waits for the window.
 * @param onUndoBarsTap Puts the bars back as they were before the tap that ran at once.
 * @param pressProbe The page's answer about a press that ended after a long hold; null when it cannot be asked.
 * @param pageStamp Changes whenever the page turns; compared between the press down and the tap's action.
 * @param onContentTap Resolves a native content tap before zone or double-tap actions.
 *                     Returns what to do when the content handled it (even with navigation disabled), null when not.
 */
@Composable
internal fun Modifier.readerGestures(
    containerSize: IntSize,
    detectDoubleTaps: Boolean = false,
    doubleTapTimeoutMs: Int = DEFAULT_DOUBLE_TAP_TIMEOUT_MS,
    tapNavigationEnabled: Boolean = true,
    tapZonesEnabled: Boolean = true,
    onZoomChange: (scale: Double) -> Unit,
    onZoomEnd: (finalScale: Double) -> Unit,
    onLeftTap: () -> Unit,
    onRightTap: () -> Unit,
    onMiddleTap: () -> Unit,
    onDoubleTap: () -> Unit = {},
    tapOnlyMovesBars: (xFraction: Double) -> Boolean = { false },
    onUndoBarsTap: () -> Unit = {},
    onContentTap: suspend () -> (() -> Unit)? = { null },
    pressProbe: suspend () -> PagePress? = { null },
    pageStamp: () -> Any? = { null },
): Modifier {
    val currentOnZoomChange = rememberUpdatedState(onZoomChange)
    val currentOnZoomEnd = rememberUpdatedState(onZoomEnd)
    val currentOnLeftTap = rememberUpdatedState(onLeftTap)
    val currentOnRightTap = rememberUpdatedState(onRightTap)
    val currentOnMiddleTap = rememberUpdatedState(onMiddleTap)
    val currentOnDoubleTap = rememberUpdatedState(onDoubleTap)
    val currentTapOnlyMovesBars = rememberUpdatedState(tapOnlyMovesBars)
    val currentOnUndoBarsTap = rememberUpdatedState(onUndoBarsTap)
    val currentOnContentTap = rememberUpdatedState(onContentTap)
    val currentOnPressProbe = rememberUpdatedState(pressProbe)
    val currentPageStamp = rememberUpdatedState(pageStamp)

    return this.pointerInput(containerSize, detectDoubleTaps, doubleTapTimeoutMs, tapNavigationEnabled, tapZonesEnabled) {
        val touchSlop = viewConfiguration.touchSlop
        var lastTapTimeMs = 0L
        var lastRanNow = false
        var pendingTapJob: Job? = null
        val scope = CoroutineScope(coroutineContext)

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var lastEventMs = down.uptimeMillis
            val downPosition = down.position
            val downWallMs = nowMillis()
            com.retro99.reader.ui.tts.TtsTrace.log("tap.down", "x" to down.position.x, "w" to containerSize.width, "consumed" to down.isConsumed, "zonesOn" to tapZonesEnabled)
            var zoomAccumulator = 1f
            var gestureActive = false
            var isSingleTap = true
            var maxDrift = 0f
            val stampAtDown = currentPageStamp.value()

            do {
                val event = awaitPointerEvent(PointerEventPass.Main)
                lastEventMs = event.changes.maxOf { it.uptimeMillis }
                if (event.changes.size >= 2) {
                    isSingleTap = false
                    val zoomChange = event.calculateZoom()

                    if (zoomChange != 1f) {
                        zoomAccumulator *= zoomChange
                    }

                    val shouldStartZoom = zoomAccumulator < 0.80f || zoomAccumulator > 1.20f
                    if (gestureActive || shouldStartZoom) {
                        gestureActive = true
                        currentOnZoomChange.value(zoomAccumulator.toDouble())
                        event.changes.forEach {
                            if (it.positionChanged()) it.consume()
                        }
                    }
                } else if (isSingleTap) {
                    maxDrift = maxOf(maxDrift, event.changes.maxOf { (it.position - downPosition).getDistance() })
                }
            } while (event.changes.any { it.pressed })

            // Gesture ended
            if (gestureActive) {
                currentOnZoomEnd.value(zoomAccumulator.toDouble())
            }

            // A finger that rolled or a thick E-ink glass drifts past one touch slop without any swipe: that is still a tap,
            // unless the page turned meanwhile (decided below, once the page has settled).
            if (!isTapDrift(maxDrift, touchSlop)) isSingleTap = false

            // Handle taps for page navigation and controls toggle. A long press belongs to
            // the native content (text selection), never to the zones: on iOS the Compose
            // gesture outlives the native selection start and would flip the page or toggle
            // the controls; on Android the same hold inside the middle zone toggled them.
            val heldMs = pressHeldMs(down.uptimeMillis, lastEventMs, nowMillis() - downWallMs)
            val isLongPress = heldMs >= viewConfiguration.longPressTimeoutMillis
            com.retro99.reader.ui.tts.TtsTrace.log("tap.up", "single" to isSingleTap, "long" to isLongPress, "zonesOn" to tapZonesEnabled, "w" to containerSize.width, "ms" to heldMs, "driftPx" to maxDrift)
            if (isSingleTap && tapZonesEnabled && containerSize.width > 0) {
                val tapX = down.position.x
                val leftThird = containerSize.width / 3f
                val rightThird = containerSize.width * 2f / 3f
                val currentTimeMs = nowMillis()

                // Determine tap action based on region and whether tap navigation is enabled
                val tapAction: (() -> Unit)? = when {
                    tapX < leftThird -> if (tapNavigationEnabled) currentOnLeftTap.value else null
                    tapX > rightThird -> if (tapNavigationEnabled) currentOnRightTap.value else null
                    else -> currentOnMiddleTap.value // Middle tap always works (toggles controls)
                }

                // Native WebViews may consume even empty-page taps. Ask the content
                // explicitly rather than treating interop consumption as a saved hit.
                scope.launch {
                    // A long press on a link, footnote or image, or one that started a text selection, belongs to it; one that
                    // did not is a tap (a slow press on an E-ink screen is the same press). The page says which, within a bound.
                    if (isLongPress && !longPressActsAsTap { currentOnPressProbe.value() }) return@launch
                    val savedHit = savedTapHit { currentOnContentTap.value() }
                    com.retro99.reader.ui.tts.TtsTrace.log("tap.content", "savedHit" to savedHit, "hasAction" to (tapAction != null))
                    if (savedHit) {
                        pendingTapJob?.cancel()
                        pendingTapJob = null
                        lastTapTimeMs = 0L
                        lastRanNow = false
                        return@launch
                    }
                    if (tapAction == null) return@launch
                    // A press that drifted turned the page if the page changes within a moment: that is the swipe, not also a tap.
                    if (maxDrift > touchSlop && pageTurnedWithin(stampAtDown) { currentPageStamp.value() }) {
                        com.retro99.reader.ui.tts.TtsTrace.log("tap.drift.turned", "driftPx" to maxDrift)
                        return@launch
                    }
                    val step = planZoneTap(
                        detectDoubleTaps = detectDoubleTaps,
                        sinceLastTapMs = currentTimeMs - lastTapTimeMs,
                        windowMs = doubleTapTimeoutMs,
                        undoable = currentTapOnlyMovesBars.value(tapX / containerSize.width.toDouble()),
                        lastRanNow = lastRanNow,
                    )
                    com.retro99.reader.ui.tts.TtsTrace.log("ui.zoneTap", "step" to step.name, "sinceMs" to (currentTimeMs - lastTapTimeMs))
                    when (step) {
                        ZoneTapStep.NOW -> tapAction()
                        ZoneTapStep.NOW_UNDOABLE -> {
                            lastTapTimeMs = currentTimeMs
                            lastRanNow = true
                            tapAction()
                        }
                        ZoneTapStep.AFTER_WINDOW -> {
                            lastTapTimeMs = currentTimeMs
                            lastRanNow = false
                            pendingTapJob?.cancel()
                            pendingTapJob = scope.launch {
                                delay(doubleTapTimeoutMs.toLong())
                                tapAction()
                            }
                        }
                        ZoneTapStep.DOUBLE, ZoneTapStep.DOUBLE_UNDO -> {
                            pendingTapJob?.cancel()
                            pendingTapJob = null
                            if (step == ZoneTapStep.DOUBLE_UNDO) currentOnUndoBarsTap.value()
                            lastTapTimeMs = 0L
                            lastRanNow = false
                            currentOnDoubleTap.value()
                        }
                    }
                }
            }
        }
    }
}

/**
 * How long a press was held. The pointer times say it; only when the last event carries none after the press down (a press-and-hold
 * on a link is cancelled by the page, and the last event then repeats the down's time) does the wall clock [wallMs] stand in.
 * The wall clock alone would make a quick tap long whenever the main thread stalls before the up is handled.
 */
internal fun pressHeldMs(downMs: Long, lastEventMs: Long, wallMs: Long): Long =
    if (lastEventMs > downMs) lastEventMs - downMs else wallMs

/** How long a drifted press waits for the page to settle before it is judged: Readium turns a page asynchronously. */
internal const val PAGE_SETTLE_MS = 300L

/** Whether the page [stamp] changes from [stampAtDown] within [PAGE_SETTLE_MS]: the press was the swipe that turned it. */
internal suspend fun pageTurnedWithin(stampAtDown: Any?, stamp: () -> Any?): Boolean {
    var waited = 0L
    while (stamp() == stampAtDown) {
        if (waited >= PAGE_SETTLE_MS) return false
        delay(20)
        waited += 20
    }
    return true
}

/** Whether a press that drifted [maxDriftPx] is still a tap: within two touch slops (a rolling finger, thick glass); the page turn is judged separately. */
internal fun isTapDrift(maxDriftPx: Float, touchSlop: Float): Boolean = maxDriftPx <= touchSlop * 2f
