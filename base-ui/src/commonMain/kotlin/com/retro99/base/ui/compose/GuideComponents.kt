package com.retro99.base.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.replay.noSessionReplay

// First-time guide: the two tip components and the hooks screens use to feed the guide (design hand-off,
// "Pattern, and why" and "Modes"). The engine lives in feature/onboarding; screens only see [GuideEvents].

/** What a screen tells the guide, and the slot where a one-line hint appears. */
interface GuideEvents {
    fun event(name: String)
    fun voiceReady(ready: Boolean)
    fun readerPlaybackReady(ready: Boolean, controlsPersistent: Boolean = false) = Unit
    @Composable fun inlinePlayerTipShowing(): Boolean = false
    @Composable fun InlinePlayerTip() = Unit
    /** Whether read-aloud is playing right now (the player tips only teach Play while it is not). */
    fun playing(playing: Boolean) = Unit
    /** True while the guide means to teach [id] itself (tips on, not yet seen). */
    fun willTeach(id: String): Boolean
    /** True while a coach mark points at a control: the screen keeps that control up (QA-BUG-2710). */
    @Composable fun anchoredTipShowing(): Boolean = false
    /** The reader tapped the page to move the bars while a tip showed: that is dismissing it, so it counts as seen. */
    fun tipTapped() = Unit
    /** Draws the one-line hint for tip [id] here while it is the active tip; nothing otherwise. */
    @Composable fun HintSlot(id: String)
}

/** What Settings > Help > Tips reads and changes. Null (no guide provided) hides the rows. */
interface GuideSettings {
    val tipsOn: kotlinx.coroutines.flow.StateFlow<Boolean>
    val seen: kotlinx.coroutines.flow.StateFlow<Int>
    val total: Int
    fun setTipsOn(on: Boolean)
    fun reset()
    /** Opens the setup tour again, read-only (Settings > Help > Replay the tour). */
    fun replayTour()
}

val LocalGuideSettings = staticCompositionLocalOf<GuideSettings?> { null }

/** Used where no guide is provided (tests, previews): nothing happens. */
object NoGuideEvents : GuideEvents {
    override fun event(name: String) = Unit
    override fun voiceReady(ready: Boolean) = Unit
    override fun willTeach(id: String) = false
    @Composable override fun HintSlot(id: String) = Unit
}

val LocalGuideEvents = staticCompositionLocalOf<GuideEvents> { NoGuideEvents }

/** A control a coach mark can point at: where it is on the window and what takes focus back when the tip closes. */
class TipAnchor(val bounds: IntRect, val focus: FocusRequester)

/** The controls on screen that carry [tipAnchor]. [ids] is what the engine needs to know; [bounds] places the mark. */
class TipAnchors {
    private val map = mutableStateMapOf<String, TipAnchor>()
    val ids: Set<String> get() = map.keys.toSet()
    operator fun get(id: String): TipAnchor? = map[id]
    internal fun put(id: String, anchor: TipAnchor) { map[id] = anchor }
    /** Removes [id] only while it still belongs to [owner]: a list item leaving must not drop the grid item that replaced it. */
    internal fun remove(id: String, owner: FocusRequester) { if (map[id]?.focus === owner) map.remove(id) }
}

val LocalTipAnchors = staticCompositionLocalOf<TipAnchors?> { null }

/** Marks this control as the target of tip [id]. Does nothing where no guide is provided. */
fun Modifier.tipAnchor(id: String, fullyVisible: Boolean = false): Modifier = composed {
    val anchors = LocalTipAnchors.current
    if (anchors == null) Modifier else {
        val focus = remember { FocusRequester() }
        DisposableEffect(anchors, id) { onDispose { anchors.remove(id, focus) } }
        Modifier.focusRequester(focus).onGloballyPositioned { c ->
            val r = c.boundsInWindow()
            // Scrolled out of sight: the control is not on screen, so its tip waits.
            if (r.isEmpty || (fullyVisible && (r.width + 1 < c.size.width || r.height + 1 < c.size.height))) {
                anchors.remove(id, focus)
            } else {
                anchors.put(id, TipAnchor(IntRect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()), focus))
            }
        }
    }
}

/** Outline of a coach mark and its caret, same colour and width as the ring round the control: accent 2 dp, ink 3 dp on E-ink. */
fun markOutlineColor(eink: Boolean, accent: Color, ink: Color): Color = if (eink) ink else accent
fun markOutlineWidth(eink: Boolean): Dp = if (eink) 3.dp else 2.dp

/** Border of a tip: 1 dp on Day and Night, 3 dp ink on an E-ink coach mark, 2 dp on an E-ink hint. */
fun guideBorder(eink: Boolean, mark: Boolean): Dp = if (!eink) 1.dp else if (mark) 3.dp else 2.dp

/** Text size of a tip: never under 13 sp, 15 sp on E-ink. */
fun guideTextSize(eink: Boolean, mark: Boolean): TextUnit = if (eink) 15.sp else if (mark) 14.sp else 13.sp

/** Inner padding of a coach mark: the text on the left and the buttons on the right and bottom sit the same distance from the outline. */
val CardPadStart = 16.dp
val CardPadEnd = 16.dp
val CardPadTop = 12.dp
val CardPadBottom = 12.dp

private val TipCorner = RoundedCornerShape(14.dp)
private fun Modifier.escapeCloses(onEsc: () -> Unit): Modifier = onPreviewKeyEvent {
    if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { onEsc(); true } else false
}

@Composable
private fun TipCross(label: String, onClose: () -> Unit, size: Dp = 44.dp) {
    val colors = Ember.colors
    Box(
        Modifier.size(size).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.Close, null, tint = colors.ink2, modifier = Modifier.size(18.dp)) }
}

@Composable
private fun Modifier.tipSurface(mark: Boolean): Modifier {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    return if (eink) clip(TipCorner).background(colors.bg).border(guideBorder(true, mark), colors.ink, TipCorner)
    else if (mark) emberFloatingSurface(TipCorner).border(markOutlineWidth(false), markOutlineColor(false, colors.accent, colors.ink), TipCorner)
    else emberFloatingSurface(TipCorner)
}

/**
 * A coach mark: a card by the control it explains, with the tip, "Got it" and "Turn off tips". No scrim, no focus trap.
 * Focus moves into it when it shows (the host gives focus back to the control when it closes); Esc calls [onEsc].
 */
@Composable
fun CoachMark(
    text: String,
    paneTitle: String,
    gotItLabel: String,
    turnOffLabel: String,
    dismissLabel: String,
    onGotIt: () -> Unit,
    onTurnOff: () -> Unit,
    onClose: () -> Unit,
    onEsc: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val size = guideTextSize(Ember.style.isEink, mark = true)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(
        modifier.widthIn(max = 320.dp).tipSurface(mark = true)
            .focusRequester(focus).focusable().escapeCloses(onEsc)
            .semantics { this.paneTitle = paneTitle }
            .padding(start = CardPadStart, top = CardPadTop, bottom = CardPadBottom, end = CardPadEnd),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 10.dp)) {
                // The pane title already says "Tip" to a screen reader; the printed label is for the eye only.
                Text(paneTitle, Modifier.noSessionReplay().clearAndSetSemantics {}, color = colors.accentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(text, color = colors.ink, fontSize = size, lineHeight = size * 1.35f)
            }
            // The cross keeps its place in the corner while the card keeps its inner padding on the right.
            Box(Modifier.offset(x = CardPadEnd - 4.dp)) { TipCross(dismissLabel, onClose) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            EmberButton(turnOffLabel, onTurnOff, style = EmberButtonStyle.Text, compact = true, modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp))
            EmberButton(gotItLabel, onGotIt, compact = true, modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp))
        }
    }
}

/**
 * A one-line hint: a polite live region in a slot of its screen. It never takes focus; its cross says [dismissLabel].
 */
@Composable
fun HintLine(
    text: String,
    dismissLabel: String,
    onClose: () -> Unit,
    onEsc: () -> Unit,
    modifier: Modifier = Modifier,
    dismissSize: Dp = 44.dp,
) {
    val colors = Ember.colors
    val size = guideTextSize(Ember.style.isEink, mark = false)
    Row(
        modifier.fillMaxWidth().tipSurface(mark = false).escapeCloses(onEsc).padding(start = 12.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Lightbulb, null, tint = colors.accentText, modifier = Modifier.padding(end = 8.dp).size(18.dp))
        Text(
            text, Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = colors.ink, fontSize = size, lineHeight = size * 1.35f,
        )
        TipCross(dismissLabel, onClose, dismissSize)
    }
}

/** Caret of a coach mark: [CaretWidth] by [CaretHeight], same fill and outline as the card. [up] points it up (card below its control). */
val CaretWidth = 20.dp
val CaretHeight = 10.dp

@Composable
fun TipCaret(up: Boolean, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val fill = if (eink) colors.bg else colors.surface
    val line = markOutlineColor(eink, colors.accent, colors.ink)
    val w = markOutlineWidth(eink)
    Canvas(modifier.size(CaretWidth, CaretHeight)) {
        val tip = if (up) Offset(size.width / 2, 0f) else Offset(size.width / 2, size.height)
        val a = if (up) Offset(0f, size.height) else Offset(0f, 0f)
        val b = if (up) Offset(size.width, size.height) else Offset(size.width, 0f)
        val path = Path().apply { moveTo(a.x, a.y); lineTo(tip.x, tip.y); lineTo(b.x, b.y); close() }
        drawPath(path, fill)
        val edge = Path().apply { moveTo(a.x, a.y); lineTo(tip.x, tip.y); lineTo(b.x, b.y) }
        drawPath(edge, line, style = Stroke(w.toPx()))
    }
}

/** Ring round the control a coach mark points at: accent 2 dp, ink 3 dp on E-ink; it fills its box, which the host sizes to the control plus [RingGap]. */
val RingGap = 3.dp

@Composable
fun TipRing(modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    Box(modifier.border(if (eink) 3.dp else 2.dp, if (eink) colors.ink else colors.accent, RoundedCornerShape(14.dp)))
}
