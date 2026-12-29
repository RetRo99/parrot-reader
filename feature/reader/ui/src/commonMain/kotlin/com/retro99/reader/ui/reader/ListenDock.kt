package com.retro99.reader.ui.reader

import com.retro99.base.ui.gesture.excludeFromSystemGestures
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.withFrameNanos
import co.touchlab.kermit.Logger
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.listen_dock_title
import resources.translations.listen_line_cant_start
import resources.translations.listen_line_natural_voice
import resources.translations.listen_line_narration
import resources.translations.listen_line_paused
import resources.translations.listen_line_browser_voice
import resources.translations.listen_line_phone_voice
import com.retro99.base.ui.platform.isWebPlatform
import resources.translations.listen_line_playing
import resources.translations.listen_line_playing_offline
import resources.translations.listen_line_ready_offline
import resources.translations.listen_line_starting
import resources.translations.reader_position
import resources.translations.reader_scrub_cancel
import resources.translations.reader_scrub_go_to

/** What the Listen dock shows. The Play button is the same in every state; [line] says the state in words. */
internal data class ListenDockUi(
    val line: ListenLine,
    /** Reading is on: the button shows Pause. */
    val isPlaying: Boolean,
    /** On but nothing audible yet. */
    val isLoading: Boolean,
    /** Chapter progress while listening; null when idle (no line). */
    val progress: Float?,
    val playLabel: String,
    /** The fix button's label for an error ("Use phone voice"); null when there is none. */
    val fixLabel: String? = null,
)

/**
 * The Listen dock (design/specs/reader-redesign.md section 3): one round orange Play button, the title
 * and one state line, a chevron that opens the listening sheet, and a thin progress line. Nothing on it
 * changes colour or name with the state; the words under the title do (QA-BUG-0582).
 */
@Composable
internal fun ListenDock(
    ui: ListenDockUi,
    isEink: Boolean,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    onFix: () -> Unit,
    modifier: Modifier = Modifier,
    /** Any use of the dock: the reader's idle clock starts over. */
    onInteraction: () -> Unit = {},
    openFocus: FocusRequester? = null,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(20.dp)
    val failed = ui.line.state == ListenState.ERROR
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clipFill(if (isEink) colors.surface else colors.bg, shape)
                .then(if (isEink) Modifier.border(2.dp, colors.line, shape) else Modifier),
        ) {
            ListenPlayerRow(
                kind = com.retro99.books.domain.model.BookType.EBOOK,
                title = ui.line.title,
                state = ui.line.text,
                isPlaying = ui.isPlaying,
                isLoading = ui.isLoading,
                isEink = isEink,
                playLabel = ui.playLabel,
                announceState = ui.line.state != ListenState.PLAYING && ui.line.state != ListenState.OFFLINE,
                keepStateSeparatorsWithPreviousWord = ui.line.state == ListenState.IDLE,
                failed = failed,
                verticalPadding = 8.dp,
                onPlay = { onInteraction(); onPlay() },
                onOpen = { onInteraction(); onOpen() },
                openFocus = openFocus,
            )
            ui.progress?.let { ProgressLine(it, isEink) }
        }
        ui.fixLabel?.let { fix ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                EmberButton(text = fix, onClick = { onInteraction(); onFix() }, style = EmberButtonStyle.Outline, compact = true)
            }
        }
    }
}

/** Focus leaving the slider drops a waiting destination, unless the whole window lost focus (TalkBack's actions menu) or E-ink keeps its card. */
internal fun clearsPendingOnFocusLoss(hasFocus: Boolean, windowFocused: Boolean, isEink: Boolean) = !hasFocus && windowFocused && !isEink

/**
 * The chapter's place as a slider with the page and time words under it. Drag, then release, to jump.
 * [onScrubbing] is true while a finger is on it, so the reader keeps its controls up, and [onInteraction]
 * restarts the idle clock on every move. If the panel goes anyway mid-drag, the jump the thumb shows is made.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderScrubber(
    progress: Float,
    start: String,
    end: String,
    state: String,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onInteraction: () -> Unit = {},
    onScrubbing: (Boolean) -> Unit = {},
    /** The return dot (R3): where on this chapter's track the reader left from, 0..1; null when it is in another chapter. */
    returnDot: Float? = null,
    chapterTicks: List<Double> = emptyList(),
    /** Top-level contents entries: drawn instead of [chapterTicks] when those would crowd the track. */
    partTicks: List<Double> = emptyList(),
    /** Names the destination while the thumb is held (the drag label); null leaves the label out. */
    scrub: ScrubDragInfo? = null,
    /** Window y of the top of the mini player card above the scrubber, when it is showing: the drag label sits above it. */
    playerTop: () -> Float? = { null },
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val windowInfo = androidx.compose.ui.platform.LocalWindowInfo.current
    var dragged by remember { mutableStateOf<Float?>(null) }
    // E-ink: a tap picks a destination that waits in a card (no drag, no animation) until Go.
    var pending by remember { mutableStateOf<Float?>(null) }
    // True from a finger going down until the slider reports the gesture finished: the slider also calls
    // onValueChangeFinished after every arrow key and every accessibility adjust, which must not seek.
    val touching = remember { BooleanArray(1) }
    LaunchedEffect(scrub == null) { if (scrub == null) pending = null }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val dragging by source.collectIsDraggedAsState()
    val held = dragged != null || pressed || dragging
    val seek by rememberUpdatedState(onSeek)
    val scrubbing by rememberUpdatedState(onScrubbing)
    LaunchedEffect(held) { scrubbing(held) }
    // The idle clock can still remove the panel (and this slider) under a finger: the seek is not lost with it.
    DisposableEffect(Unit) {
        onDispose {
            dragged?.let(seek) // a destination still waiting for Go or Enter is dropped, not sought
            pending = null
            scrubbing(false)
        }
    }
    val name = stringResource(StringRes.reader_position)
    val cancelLabel = stringResource(StringRes.reader_scrub_cancel)
    // The jump the thumb shows is made: a held thumb's value, else the destination a key or TalkBack adjust left waiting.
    val go: () -> Unit = { (dragged ?: pending)?.let(seek); dragged = null; pending = null; onInteraction() }
    Column(modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        val value = dragged ?: pending ?: progress.coerceIn(0f, 1f)
        val bubbleText = scrub?.let { scrubBubbleText(value, it) }
        val shown = (held || pending != null) && !isEink && bubbleText != null
        // The destination is the slider's state whenever there is one, for TalkBack as well as for a held thumb.
        val spoken = if (held || pending != null) bubbleText?.spoken() else null
        val goToLabel = stringResource(StringRes.reader_scrub_go_to, spoken.orEmpty())
        val sliderModifier = Modifier.fillMaxWidth().heightIn(min = 32.dp).excludeFromSystemGestures()
            .pointerInput(Unit) {
                // touching runs from the first finger down to the last one up (or cancelled), judged after the slider handled it.
                // The clear waits one frame (the slider's own drag-stop, onFinished, runs first) in its own coroutine, so a finger
                // that lands within that frame is seen; a newer press makes the older clear stand down (QA-BUG-3495).
                coroutineScope {
                    var press = 0
                    var lastMove = Long.MIN_VALUE
                    while (true) {
                        awaitPointerEventScope {
                            do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.none { it.pressed && !it.previousPressed })
                            touching[0] = true
                            press++
                            Logger.d(tag = "ScrubDrag") { "down size=$size" }
                            do {
                                val e = awaitPointerEvent(PointerEventPass.Final)
                                val now = e.changes.firstOrNull()?.uptimeMillis ?: 0L
                                if (e.type != PointerEventType.Move || now - lastMove >= 100L) {
                                    lastMove = now
                                    Logger.d(tag = "ScrubDrag") { "pointer ${e.type} pos=${e.changes.firstOrNull()?.position} consumed=${e.changes.any { it.isConsumed }}" }
                                }
                            } while (e.changes.any { it.pressed })
                        }
                        val mine = press
                        launch { withFrameNanos { }; if (press == mine) touching[0] = false }
                    }
                }
            }
            .onFocusChanged {
                if (clearsPendingOnFocusLoss(it.hasFocus, windowInfo.isWindowFocused, isEink) && pending != null) { pending = null; onInteraction() }
            }
            .onPreviewKeyEvent { event ->
                // Arrow keys move the destination (the slider does that); Enter commits it and Escape drops it.
                if (event.type != KeyEventType.KeyDown || (dragged ?: pending) == null) false
                else when (event.key) {
                    Key.Enter, Key.NumPadEnter -> { go(); true }
                    Key.Escape -> { dragged = null; pending = null; true }
                    else -> false
                }
            }
            .semantics {
                contentDescription = name
                stateDescription = spoken ?: state
                // TalkBack has no Enter: while a destination waits, double-tap and two actions commit or drop it.
                if (pending != null && spoken != null) {
                    onClick { go(); true }
                    customActions = listOf(
                        CustomAccessibilityAction(goToLabel) { go(); true },
                        CustomAccessibilityAction(cancelLabel) { pending = null; onInteraction(); true },
                    )
                }
            }
        val onChange: (Float) -> Unit = {
            Logger.d(tag = "ScrubDrag") { "onChange $it touching=${touching[0]}" }
            if (touching[0]) dragged = it else pending = it
            onInteraction()
        }
        val onFinished: () -> Unit = {
            Logger.d(tag = "ScrubDrag") { "onFinished touching=${touching[0]} dragged=$dragged" }
            if (touching[0]) {
                touching[0] = false
                val target = dragged
                if (isEink && scrub != null && target != null) pending = target
                else if (target != null) { seek(target); pending = null }
                dragged = null
            }
            onInteraction()
        }
        val fade by animateFloatAsState(if (shown) 1f else 0f, if (isEink) snap() else tween(150), label = "scrub-bubble")
        var lastText by remember { mutableStateOf<ScrubBubbleText?>(null) }
        if (bubbleText != null && shown) lastText = bubbleText
        var lastThumb by remember { mutableStateOf(0f) }
        if (shown) lastThumb = value
        Box(contentAlignment = Alignment.Center) {
            if (!isEink && (shown || fade > 0f)) lastText?.let { ScrubBubblePopup(it, lastThumb, fade, playerTop) }
            if (isEink) {
                // E-ink draws no solid bar: an outlined track, the read part filled, and a solid thumb (QA-BUG-0718).
                Slider(
                    value = value, onValueChange = onChange, onValueChangeFinished = onFinished, modifier = sliderModifier,
                    interactionSource = source,
                    thumb = { Box(Modifier.size(24.dp).clipFill(colors.ink, CircleShape)) },
                    track = { sliderState -> EinkScrubberTrack(sliderState.value.coerceIn(0f, 1f)) },
                )
            } else {
                Slider(
                    value = value, onValueChange = onChange, onValueChangeFinished = onFinished, modifier = sliderModifier,
                    interactionSource = source,
                )
            }
            if (chapterTicks.isNotEmpty() || partTicks.isNotEmpty()) {
                androidx.compose.foundation.Canvas(
                    Modifier.fillMaxWidth().height(12.dp).padding(horizontal = 12.dp).noSessionReplay().clearAndSetSemantics {},
                ) {
                    // The track is the canvas less the 12dp padding on each side, which the canvas modifier already removed.
                    visibleChapterTicks(chapterTicks, partTicks, size.width / density).forEach { tick ->
                        val x = size.width * tick.toFloat()
                        drawLine(colors.ink2, androidx.compose.ui.geometry.Offset(x, 0f),
                            androidx.compose.ui.geometry.Offset(x, size.height), strokeWidth = 1.dp.toPx())
                    }
                }
            }
            returnDot?.let { ReturnDot(it.coerceIn(0f, 1f), isEink) }
        }
        val waiting = pending
        if (isEink && scrub != null && waiting != null) {
            EinkDestinationCard(
                scrubBubbleText(waiting, scrub),
                canStepBack = scrub.index.stepChapter(waiting, -1) != null,
                canStepOn = scrub.index.stepChapter(waiting, 1) != null,
                onStep = { d -> scrub.index.stepChapter(waiting, d)?.let { pending = it } },
                onGo = { seek(waiting); pending = null },
                onCancel = { pending = null },
            )
        }
        // Two lines each, so a long language at a big font size wraps instead of being cut off.
        if (start.isNotEmpty() || end.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(start, color = colors.ink2, fontSize = 13.sp, maxLines = 2, modifier = Modifier.weight(1f))
            Text(end, color = colors.ink2, fontSize = 13.sp, maxLines = 2, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
    }
}

/**
 * The return dot on the scrubber (R3): a ring at [fraction] of the track. It takes no touches, so the slider under it still
 * moves, and a screen reader skips it: its button is the "Back to page N" chip.
 */
@Composable
private fun ReturnDot(fraction: Float, isEink: Boolean) {
    val colors = Ember.colors
    // The slider's thumb is 20dp and inset 10dp each side: a 10dp dot in a row padded 5dp lands on the same x.
    Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp).noSessionReplay().clearAndSetSemantics {}) {
        if (fraction > 0f) Spacer(Modifier.weight(fraction))
        Box(
            Modifier.size(10.dp)
                .clipFill(if (isEink) colors.surface else colors.accent, CircleShape)
                .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.ink else colors.surface, CircleShape),
        )
        if (fraction < 1f) Spacer(Modifier.weight(1f - fraction))
    }
}

/** A position slider that draws the E-ink outlined track and solid thumb there and the Material one elsewhere (QA-BUG-0718). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EinkAwareSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (Ember.style.isEink) {
        Slider(
            value = value, onValueChange = onValueChange, onValueChangeFinished = onValueChangeFinished, modifier = modifier,
            thumb = { Box(Modifier.size(24.dp).clipFill(Ember.colors.ink, CircleShape)) },
            track = { sliderState -> EinkScrubberTrack(sliderState.value.coerceIn(0f, 1f)) },
        )
    } else {
        Slider(value = value, onValueChange = onValueChange, onValueChangeFinished = onValueChangeFinished, modifier = modifier)
    }
}

@Composable
private fun EinkScrubberTrack(fraction: Float) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(12.dp)
            .testTag("scrubber-track-outline")
            .clipFill(colors.surface, shape)
            .border(2.dp, colors.line, shape),
    ) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(colors.ink))
    }
}

/** The state line's fixed phrases in the app's language. */
@Composable
internal fun rememberListenWords(): ListenWords = ListenWords(
    listenFromHere = stringResource(StringRes.listen_dock_title),
    naturalVoice = stringResource(StringRes.listen_line_natural_voice),
    phoneVoice = stringResource(if (isWebPlatform()) StringRes.listen_line_browser_voice else StringRes.listen_line_phone_voice),
    readyOffline = stringResource(StringRes.listen_line_ready_offline),
    narration = stringResource(StringRes.listen_line_narration),
    starting = stringResource(StringRes.listen_line_starting, LISTEN_GAP),
    playing = stringResource(StringRes.listen_line_playing),
    playingOffline = stringResource(StringRes.listen_line_playing_offline),
    paused = stringResource(StringRes.listen_line_paused),
    cantStart = stringResource(StringRes.listen_line_cant_start, LISTEN_GAP),
)

/**
 * Whether the device has no network, checked every few seconds while [active] (audio plays). False when the
 * platform cannot tell or the app gives no [DeviceOnline]: it never claims "offline" without knowing.
 */
@Composable
internal fun rememberDeviceOffline(active: Boolean): Boolean {
    val koin = org.koin.compose.getKoin()
    val online = remember(koin) { runCatching { koin.getOrNull<com.retro99.server.api.DeviceOnline>() }.getOrNull() }
    var offline by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(active, online) {
        offline = false
        if (online == null || !active) return@LaunchedEffect
        while (true) {
            offline = !online.isOnline()
            kotlinx.coroutines.delay(4_000)
        }
    }
    return offline
}
