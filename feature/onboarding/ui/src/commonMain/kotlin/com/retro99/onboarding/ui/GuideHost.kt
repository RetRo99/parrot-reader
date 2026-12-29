package com.retro99.onboarding.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.compose.CoachMark
import com.retro99.base.ui.compose.CaretHeight
import com.retro99.base.ui.compose.CaretWidth
import com.retro99.base.ui.compose.RingGap
import com.retro99.base.ui.compose.TipCaret
import com.retro99.base.ui.compose.markOutlineWidth
import com.retro99.base.ui.compose.TipRing
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.GuideEvents
import com.retro99.base.ui.compose.GuideSettings
import com.retro99.base.ui.compose.HintLine
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.LocalGuideSettings
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.base.ui.compose.LocalTipAnchors
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.TipAnchors
import com.retro99.base.ui.compose.rememberScreenReaderOn
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.anchoredPopupOffset
import com.retro99.base.ui.compose.tipAnchor
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.onboarding.domain.guide.DismissHow
import com.retro99.onboarding.domain.guide.GuideEngine
import com.retro99.onboarding.domain.guide.GuideEnv
import com.retro99.onboarding.domain.guide.GuideMode
import com.retro99.onboarding.domain.guide.GuidePlatform
import com.retro99.onboarding.domain.guide.GuideRegistry
import com.retro99.onboarding.domain.guide.TipKind
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.guide_cn_done
import resources.translations.guide_dismiss
import resources.translations.guide_got_it
import resources.translations.guide_lib_add
import resources.translations.guide_lib_connect
import resources.translations.guide_lib_open
import resources.translations.guide_lib_open_web
import resources.translations.guide_lib_voice
import resources.translations.guide_lib_voice_web
import resources.translations.guide_pl_back
import resources.translations.guide_pl_back_web
import resources.translations.guide_pl_follow
import resources.translations.guide_pl_follow_web
import resources.translations.guide_pl_play
import resources.translations.guide_pl_play_web
import resources.translations.guide_pl_sleep
import resources.translations.guide_pl_sleep_inline
import resources.translations.guide_pl_speed
import resources.translations.guide_pl_speed_inline
import resources.translations.guide_pl_voice
import resources.translations.guide_pl_voice_inline
import resources.translations.guide_rd_highlight
import resources.translations.guide_rd_highlight_web
import resources.translations.guide_rd_listen
import resources.translations.guide_rd_listen_web
import resources.translations.guide_rd_look
import resources.translations.guide_rd_look_web
import resources.translations.guide_rd_toc
import resources.translations.guide_rd_toc_web
import resources.translations.guide_rd_zones
import resources.translations.guide_rd_zones_screen_reader
import resources.translations.guide_rd_zones_web
import resources.translations.guide_tip_pane
import resources.translations.guide_turn_off
import resources.translations.guide_turned_off_toast

/** Which tip text to use: the pointer text on the web, the touch text everywhere else (E-ink included). */
fun guideTextRes(
    id: String,
    web: Boolean,
    screenReader: Boolean = false,
    inlinePlayer: Boolean = false,
): StringResource = when (id) {
    "lib-open" -> if (web) StringRes.guide_lib_open_web else StringRes.guide_lib_open
    "lib-voice" -> if (web) StringRes.guide_lib_voice_web else StringRes.guide_lib_voice
    "lib-add" -> StringRes.guide_lib_add
    "lib-connect" -> StringRes.guide_lib_connect
    // Tap zones mean nothing to a screen reader: it turns pages from the page text's actions menu.
    "rd-zones" -> if (screenReader) StringRes.guide_rd_zones_screen_reader else if (web) StringRes.guide_rd_zones_web else StringRes.guide_rd_zones
    "rd-toc" -> if (web) StringRes.guide_rd_toc_web else StringRes.guide_rd_toc
    "rd-look" -> if (web) StringRes.guide_rd_look_web else StringRes.guide_rd_look
    "rd-highlight" -> if (web) StringRes.guide_rd_highlight_web else StringRes.guide_rd_highlight
    "rd-listen" -> if (web) StringRes.guide_rd_listen_web else StringRes.guide_rd_listen
    "pl-play" -> if (web) StringRes.guide_pl_play_web else StringRes.guide_pl_play
    "pl-follow" -> if (web) StringRes.guide_pl_follow_web else StringRes.guide_pl_follow
    "pl-back" -> if (web) StringRes.guide_pl_back_web else StringRes.guide_pl_back
    "pl-speed" -> if (inlinePlayer) StringRes.guide_pl_speed_inline else StringRes.guide_pl_speed
    "pl-voice" -> if (inlinePlayer) StringRes.guide_pl_voice_inline else StringRes.guide_pl_voice
    "pl-sleep" -> if (inlinePlayer) StringRes.guide_pl_sleep_inline else StringRes.guide_pl_sleep
    else -> StringRes.guide_cn_done
}

private class EngineGuideSettings(private val engine: GuideEngine, private val onReplay: () -> Unit) : GuideSettings {
    override val tipsOn = engine.tipsOn
    override val seen = engine.seenCount
    override val total = GuideRegistry.all.size
    override fun setTipsOn(on: Boolean) = engine.setTipsOn(on, "settings")
    override fun reset() = engine.reset("settings")
    override fun replayTour() = onReplay()
}

private class HubGuideEvents(private val engine: GuideEngine) : GuideEvents {
    override fun event(name: String) = engine.event(name)
    override fun voiceReady(ready: Boolean) = engine.setVoiceReady(ready)
    override fun readerPlaybackReady(ready: Boolean, controlsPersistent: Boolean) =
        engine.setReaderPlaybackReady(ready, controlsPersistent)

    @Composable
    override fun inlinePlayerTipShowing(): Boolean = engine.current.collectAsState().value?.tip?.usesInlinePlayerNote == true

    @Composable
    override fun InlinePlayerTip() {
        val active by engine.current.collectAsState()
        val tip = active?.tip?.takeIf { it.usesInlinePlayerNote } ?: return
        HintLine(
            text = stringResource(guideTextRes(tip.id, isWebPlatform(), inlinePlayer = true)),
            dismissLabel = stringResource(StringRes.guide_dismiss),
            onClose = { engine.dismiss(DismissHow.Close) },
            onEsc = { engine.dismiss(DismissHow.Esc) },
            dismissSize = 48.dp,
        )
    }

    override fun playing(playing: Boolean) = engine.setPlaying(playing)
    override fun willTeach(id: String) = engine.willTeach(id)

    override fun tipTapped() = engine.dismissMarkByTap()

    @Composable
    override fun anchoredTipShowing(): Boolean = engine.current.collectAsState().value?.tip?.kind == TipKind.Mark

    @Composable
    override fun HintSlot(id: String) {
        val active by engine.current.collectAsState()
        val dismiss = stringResource(StringRes.guide_dismiss)
        val screenReader = rememberScreenReaderOn()
        // The empty slot is the anchor the engine waits for; the hint fills it while it is the active tip.
        // 1 dp tall: an empty box would count as off screen and never be the anchor.
        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).tipAnchor(id)) {
            val tip = active?.tip
            if (tip != null && tip.id == id && tip.kind == TipKind.Line) {
                HintLine(
                    text = stringResource(guideTextRes(id, isWebPlatform(), screenReader)),
                    dismissLabel = dismiss,
                    onClose = { engine.dismiss(DismissHow.Close) },
                    onEsc = { engine.dismiss(DismissHow.Esc) },
                )
            }
        }
    }
}

/**
 * Draws the active coach mark over the app (no scrim, no focus trap; it sits by its control and never covers it),
 * provides [LocalGuideEvents] and [LocalTipAnchors], and lets Back and Esc close a tip before anything else.
 */
@Composable
fun GuideHost(engine: GuideEngine, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val anchors = remember { TipAnchors() }
    val events = remember(engine) { HubGuideEvents(engine) }
    var replaying by remember { mutableStateOf(false) }
    val settings = remember(engine) { EngineGuideSettings(engine) { replaying = true } }
    val screenReader = rememberScreenReaderOn()
    val active by engine.current.collectAsState()
    val night = Ember.colors.bg.luminance() < 0.5f
    val widthClass = LocalWindowWidthClass.current
    val eink = Ember.style.isEink
    var hostOrigin by remember { mutableStateOf(IntOffset.Zero) }
    var hostSize by remember { mutableStateOf(IntSize.Zero) }
    var toast by remember { mutableStateOf(false) }

    LaunchedEffect(eink, night, widthClass, hostSize) {
        val mode = if (eink) GuideMode.Eink else if (night) GuideMode.Night else GuideMode.Day
        val landscape = hostSize.width > hostSize.height
        val platform = when {
            isWebPlatform() && widthClass != WindowWidthClass.Compact -> GuidePlatform.Desktop
            widthClass != WindowWidthClass.Compact -> GuidePlatform.Tablet
            landscape -> GuidePlatform.Land
            else -> GuidePlatform.Phone
        }
        engine.setEnv(GuideEnv(mode, platform))
    }
    LaunchedEffect(anchors) { androidx.compose.runtime.snapshotFlow { anchors.ids }.collect { engine.setAnchors(it) } }
    LaunchedEffect(toast) { if (toast) { delay(5000); toast = false } }
    val inlinePlayerTip = widthClass == WindowWidthClass.Compact && active?.tip?.usesInlinePlayerNote == true
    // Inline player tips leave focus on the control the listener is using.
    var lastAnchor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(active, inlinePlayerTip) {
        val now = active
        if (now != null) lastAnchor = now.tip.anchor.takeUnless { inlinePlayerTip }
        else lastAnchor?.let { id -> runCatching { anchors[id]?.focus?.requestFocus() }; lastAnchor = null }
    }

    CompositionLocalProvider(LocalGuideEvents provides events, LocalTipAnchors provides anchors, LocalGuideSettings provides settings) {
        Box(
            modifier.onGloballyPositioned { c ->
                val p = c.positionInWindow()
                hostOrigin = IntOffset(p.x.toInt(), p.y.toInt()); hostSize = IntSize(c.size.width, c.size.height)
            }.onPreviewKeyEvent {
                if (active != null && it.key == Key.Escape && it.type == KeyEventType.KeyDown) { engine.dismiss(DismissHow.Esc); true } else false
            },
        ) {
            content()
            val tip = active?.tip
            if (tip != null) NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = { engine.dismiss(DismissHow.Close) })
            val anchor = tip?.takeIf { it.kind == TipKind.Mark }?.let { anchors[it.anchor] }
            if (tip != null && anchor != null) {
                val d = LocalDensity.current
                val ringGap = with(d) { RingGap.roundToPx() }
                val caretW = with(d) { CaretWidth.roundToPx() }
                val caretH = with(d) { CaretHeight.roundToPx() }
                val margin = with(d) { 16.dp.roundToPx() }
                val corner = with(d) { 14.dp.roundToPx() }
                val bw = with(d) { markOutlineWidth(Ember.style.isEink).roundToPx() }
                // The caret tip touches the ring: the caret's base is bw inside the card.
                val gap = ringGap + caretH - bw
                val rel = IntRect(anchor.bounds.left - hostOrigin.x, anchor.bounds.top - hostOrigin.y, anchor.bounds.right - hostOrigin.x, anchor.bounds.bottom - hostOrigin.y)
                val text = stringResource(guideTextRes(tip.id, isWebPlatform(), screenReader))
                val pane = stringResource(StringRes.guide_tip_pane)
                val gotIt = stringResource(StringRes.guide_got_it)
                val turnOff = stringResource(StringRes.guide_turn_off)
                val dismiss = stringResource(StringRes.guide_dismiss)
                var below by remember { mutableStateOf(true) }
                Layout(
                    content = {
                        TipRing(Modifier.testTag("guide-ring"))
                        if (!inlinePlayerTip) {
                            CoachMark(
                                text = text, paneTitle = pane, gotItLabel = gotIt, turnOffLabel = turnOff, dismissLabel = dismiss,
                                onGotIt = { engine.dismiss(DismissHow.GotIt) },
                                onTurnOff = { engine.turnOffFromTip(); toast = true },
                                onClose = { engine.dismiss(DismissHow.Close) },
                                onEsc = { engine.dismiss(DismissHow.Esc) },
                                modifier = Modifier.testTag("guide-card"),
                            )
                            TipCaret(up = below, Modifier.testTag("guide-caret"))
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                ) { measurables, constraints ->
                    val ringRect = IntRect(rel.left - ringGap, rel.top - ringGap, rel.right + ringGap, rel.bottom + ringGap)
                    val ring = measurables[0].measure(Constraints.fixed(ringRect.width, ringRect.height))
                    if (inlinePlayerTip) {
                        return@Layout layout(constraints.maxWidth, constraints.maxHeight) {
                            ring.place(ringRect.left, ringRect.top)
                        }
                    }
                    val p = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
                    val caret = measurables[2].measure(Constraints())
                    val at = anchoredPopupOffset(rel, IntSize(p.width, p.height), IntSize(constraints.maxWidth, constraints.maxHeight), gap, margin)
                    val isBelow = at.y >= rel.bottom
                    if (isBelow != below) below = isBelow
                    val cx = (rel.center.x - caretW / 2).coerceIn(at.x + corner, (at.x + p.width - corner - caretW).coerceAtLeast(at.x + corner))
                    // The caret's base covers the card's border, so card and caret read as one outlined shape; its tip nearly meets the ring.
                    
                    val cy = if (isBelow) at.y - caretH + bw else at.y + p.height - bw
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        ring.place(ringRect.left, ringRect.top)
                        p.place(at)
                        caret.place(cx, cy)
                    }
                }
            }
            if (replaying) ReplayTour(onClose = { replaying = false })
            if (toast) {
                Text(
                    stringResource(StringRes.guide_turned_off_toast),
                    Modifier.align(Alignment.BottomCenter).padding(24.dp).clipFill(Ember.colors.ink, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
                    color = Ember.colors.bg,
                )
            }
        }
    }
}
