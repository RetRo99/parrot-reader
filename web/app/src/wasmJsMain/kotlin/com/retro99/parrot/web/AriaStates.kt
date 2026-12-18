@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
@file:OptIn(InternalComposeUiApi::class)

package com.retro99.parrot.web

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.remember
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.platform.accessibility.ComposeWebSemanticsListener
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.scene.ComposeSceneLayer
import androidx.compose.ui.scene.LocalComposeSceneContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsInfo
import androidx.compose.ui.semantics.SemanticsListener
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * Compose's web accessibility tree gives a control its role and name but never its state, so a
 * screen reader hears no tab as selected and no radio, checkbox or switch as checked. This adds
 * aria-selected and aria-checked to the elements Compose made, read from the same semantics,
 * whenever the semantics or those elements change. Ranges (a slider, a progress bar) get their
 * role and aria-valuenow/-min/-max/-valuetext, a state description becomes the value text (or
 * aria-description off a range), and a live region aria-live. Wrap the app's content in it, once.
 *
 * Compose keeps its own element-to-node map private, so an element is matched to its node by
 * role and place. Popups and dialogs have semantics of their own: the scene context is wrapped
 * so each layer they open reports its semantics here too.
 * shortcut: uses Compose's internal scene and semantics listeners (1.13.0-alpha01); recheck it
 * on every Compose upgrade, and delete it once Compose writes these states itself.
 */
@Composable
fun AriaStates(content: @Composable () -> Unit) {
    val base = LocalComposeSceneContext.current
    val webRoot = (base?.platformContext?.semanticsOwnerListener as? ComposeWebSemanticsListener)?.webSemanticsRoot
    if (base == null || webRoot == null) return content()
    val bridge = remember(webRoot) { AriaStateBridge(webRoot) }
    DisposableEffect(bridge) {
        bridge.start()
        onDispose { bridge.stop() }
    }
    val context = remember(base, bridge) { WatchedSceneContext(base, bridge) }
    CompositionLocalProvider(LocalComposeSceneContext provides context) {
        WatchOwner(bridge, layer = false)
        content()
    }
}

/** Reports the semantics of the window or layer this is composed in, while it is there. */
@Composable
private fun WatchOwner(bridge: AriaStateBridge, layer: Boolean) {
    val root = (currentComposer.applier as? AbstractApplier<*>)?.root as? LayoutNode
    DisposableEffect(root) {
        val owner = root?.owner?.semanticsOwner
        owner?.let { bridge.watch(it, layer) }
        onDispose { owner?.let { bridge.unwatch(it, layer) } }
    }
}

private class WatchedSceneContext(
    private val base: ComposeSceneContext,
    private val bridge: AriaStateBridge,
) : ComposeSceneContext by base {
    override fun createLayer(
        density: Density,
        layoutDirection: LayoutDirection,
        focusable: Boolean,
        consumePointerInputOutside: Boolean,
    ): ComposeSceneLayer =
        WatchedLayer(base.createLayer(density, layoutDirection, focusable, consumePointerInputOutside), bridge)
}

private class WatchedLayer(
    private val base: ComposeSceneLayer,
    private val bridge: AriaStateBridge,
) : ComposeSceneLayer by base {
    override fun setContent(parentCompositionContext: CompositionContext, content: @Composable () -> Unit) =
        base.setContent(parentCompositionContext) {
            WatchOwner(bridge, layer = true)
            content()
        }
}

private class AriaStateBridge(private val webRoot: JsAny) : SemanticsListener {
    private val owners = mutableSetOf<SemanticsOwner>() // in the order they opened
    private val openers = mutableMapOf<SemanticsOwner, JsAny?>() // popup to the element that had the focus
    private var pending = false
    private var stopped = false
    private var observer: JsAny? = null

    fun start() {
        deepActiveJs()
        stopped = false
        observer = observeElements(webRoot) { schedule() }
        schedule()
    }

    fun stop() {
        stopped = true
        observer?.let(::disconnect)
        observer = null
    }

    fun watch(owner: SemanticsOwner, layer: Boolean) {
        if (owners.add(owner)) owner.listeners.add(this)
        if (layer && owner !in openers) openers[owner] = focusedElement()
        schedule()
    }

    fun unwatch(owner: SemanticsOwner, layer: Boolean) {
        owners.remove(owner)
        owner.listeners.remove(this)
        if (layer && owner in openers) {
            val opener = openers.remove(owner)
            restoreFocus(webRoot, opener)
        }
    }

    override fun onSemanticsChanged(semanticsInfo: SemanticsInfo, previousSemanticsConfiguration: SemanticsConfiguration?) =
        schedule()

    // Many changes arrive in one frame, and Compose writes its elements a little later: one pass after them.
    private fun schedule() {
        if (pending || stopped) return
        pending = true
        afterTimeout(SETTLE_MS) {
            pending = false
            if (!stopped) sync()
        }
    }

    private fun sync() {
        val states = StringBuilder()
        val extras = StringBuilder()
        var focused = ""
        owners.forEach { owner ->
            // The window's own focus does not follow the browser's Tab: only a popup's counts. A
            // popup that focuses nothing itself gets the focus on its first named control.
            var popupFocus = ""
            owner.getAllSemanticsNodes(mergingEnabled = true).forEach { node ->
                val config = node.config
                if (owner in openers) config.getOrNull(SemanticsProperties.Focused)?.let { isFocused ->
                    val named = config.contains(SemanticsProperties.ContentDescription) || config.contains(SemanticsProperties.Text)
                    if (isFocused || (popupFocus.isEmpty() && named)) popupFocus = node.place() + "," + node.id
                    if (isFocused) popupFocus += ",focused"
                }
                config.extras()?.let { extras.append(node.place()).append('\t').append(it).append('\n') }
                val selected = config.getOrNull(SemanticsProperties.Selected)
                val toggle = config.getOrNull(SemanticsProperties.ToggleableState)
                if (selected == null && toggle == null) return@forEach
                states.append(node.place()).append(',')
                    .append(selected?.toString() ?: "").append(',').append(toggle?.aria() ?: selected?.toString() ?: "")
                    .append('\n')
            }
            if (popupFocus.isNotEmpty()) focused = popupFocus
        }
        applyStates(webRoot, states.toString(), focused)
        applyExtras(webRoot, extras.toString())
    }

    // Role, now, min, max, value text, live, description; tab-separated, or null with none of them.
    private fun SemanticsConfiguration.extras(): String? {
        val range = getOrNull(SemanticsProperties.ProgressBarRangeInfo)
        val state = getOrNull(SemanticsProperties.StateDescription)
        val live = getOrNull(SemanticsProperties.LiveRegion)
        if (range == null && state == null && live == null) return null
        val known = range != null && range != ProgressBarRangeInfo.Indeterminate
        val role = when {
            range == null -> ""
            contains(SemanticsActions.SetProgress) -> "slider"
            else -> "progressbar"
        }
        val liveText = when (live) {
            LiveRegionMode.Polite -> "polite"
            LiveRegionMode.Assertive -> "assertive"
            else -> ""
        }
        val fields = listOf(
            role,
            if (known) range!!.current.toString() else "",
            if (known) range!!.range.start.toString() else "",
            if (known) range!!.range.endInclusive.toString() else "",
            if (range != null) state.orEmpty() else "",
            liveText,
            if (range == null) state.orEmpty() else "",
        )
        return fields.joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
    }

    // Left, top, width, height in CSS px of the canvas, where Compose places the node's element.
    private fun SemanticsNode.place(): String {
        val density = layoutInfo.density.density
        val bounds = boundsInWindow
        return "${bounds.left / density},${bounds.top / density},${bounds.width / density},${bounds.height / density}"
    }

    private companion object {
        const val SETTLE_MS = 60
    }
}

private fun ToggleableState.aria() = when (this) {
    ToggleableState.On -> "true"
    ToggleableState.Off -> "false"
    ToggleableState.Indeterminate -> "mixed"
}

// Not the states written below, or each write would start another pass.
private fun observeElements(root: JsAny, onChange: () -> Unit): JsAny = js(
    """{ const o = new MutationObserver(() => onChange());
    o.observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ['role', 'style'] });
    return o; }""",
)

private fun disconnect(observer: JsAny): Unit = js("observer.disconnect()")

private fun afterTimeout(ms: Int, block: () -> Unit): Unit = js("{ setTimeout(() => block(), ms); }")

// Each line of [lines]: place, selected, checked; an element of the same role at the same place
// (Compose puts it over the control) gets the state. [focused]: the place and id of the node
// focused in the newest popup that has one. When it changes, the browser's focus moves to its
// element: Compose moves only its own focus (into a menu it opens), and Tab and screen readers
// follow the browser's.
private fun applyStates(root: JsAny, lines: String, focused: String): Unit = js(
    """{
    const canvas = (root.getRootNode().querySelector && root.getRootNode().querySelector('canvas')) || document.querySelector('canvas');
    const origin = canvas ? canvas.getBoundingClientRect() : { left: 0, top: 0 };
    const near = (a, b) => Math.abs(a - b) < 2;
    const at = (el, n) => { const r = el.getBoundingClientRect();
        return near(r.left - origin.left, +n[0]) && near(r.top - origin.top, +n[1]) && near(r.width, +n[2]) && near(r.height, +n[3]); };
    const nodes = lines.split('\n').filter(Boolean).map((l) => l.split(','));
    for (const el of root.querySelectorAll('[role=tab],[role=radio],[role=checkbox],[role=switch]')) {
        const n = nodes.find((n) => at(el, n));
        const tab = el.getAttribute('role') === 'tab';
        const name = tab ? 'aria-selected' : 'aria-checked';
        const value = n ? (tab ? n[4] : n[5]) : '';
        if (!value) el.removeAttribute(name);
        else if (el.getAttribute(name) !== value) el.setAttribute(name, value);
    }
    const f = focused ? focused.split(',') : null;
    const id = f ? f[4] : '';
    if (id === root.parrotFocusedId) return;
    if (!f) { root.parrotFocusedId = id; return; }
    const active = globalThis.deepActive();
    // Typing goes to Compose's own text input: never take the focus from it.
    if (active && (active.tagName === 'INPUT' || active.tagName === 'TEXTAREA')) return;
    // Not there yet: the element observer runs this again once Compose writes it.
    const el = [...root.querySelectorAll('[tabindex]')].reverse().find((el) => at(el, f));
    if (!el) return;
    root.parrotFocusedId = id;
    if (el !== active) el.focus({ preventScroll: true });
    }""",
)

// Each line of [lines]: place, then the fields of extras(). The element at that place gets them, the
// one with a name if several share it (Compose nests a merged control's own element in it); an
// element written before that no longer has a line loses them again.
private fun applyExtras(root: JsAny, lines: String): Unit = js(
    """{
    const canvas = (root.getRootNode().querySelector && root.getRootNode().querySelector('canvas')) || document.querySelector('canvas');
    const origin = canvas ? canvas.getBoundingClientRect() : { left: 0, top: 0 };
    const near = (a, b) => Math.abs(a - b) < 2;
    const at = (el, n) => { const r = el.getBoundingClientRect();
        return near(r.left - origin.left, +n[0]) && near(r.top - origin.top, +n[1]) && near(r.width, +n[2]) && near(r.height, +n[3]); };
    const NAMES = ['role', 'aria-valuenow', 'aria-valuemin', 'aria-valuemax', 'aria-valuetext', 'aria-live', 'aria-description'];
    const set = (el, name, value) => {
        if (!value) { if (el.hasAttribute(name) && el.dataset.parrotAria?.includes(name)) el.removeAttribute(name); return; }
        if (el.getAttribute(name) !== value) el.setAttribute(name, value);
    };
    const all = [...root.querySelectorAll('*')];
    const done = new Set();
    for (const line of lines.split('\n').filter(Boolean)) {
        const [place, ...fields] = line.split('\t');
        const n = place.split(',');
        const here = all.filter((el) => at(el, n));
        const el = here.find((e) => e.hasAttribute('aria-label')) || here[0];
        if (!el) continue;
        done.add(el);
        const written = [];
        NAMES.forEach((name, i) => { set(el, name, fields[i]); if (fields[i]) written.push(name); });
        el.dataset.parrotAria = written.join(' ');
    }
    for (const el of root.querySelectorAll('[data-parrot-aria]')) {
        if (done.has(el)) continue;
        for (const name of el.dataset.parrotAria.split(' ').filter(Boolean)) el.removeAttribute(name);
        delete el.dataset.parrotAria;
    }
    }""",
)

// The element that has the focus now, with its place and name, to find it again if Compose
// replaces it.
private fun focusedElement(): JsAny? = js(
    """{
    const el = globalThis.deepActive();
    if (!el) return null;
    const r = el.getBoundingClientRect();
    return { el, x: r.x, y: r.y, label: el.getAttribute('aria-label') };
    }""",
)

// Compose leaves the focus on the page itself when a popup closes, where Tab starts over from the
// top: give it back to the element that had it when the popup opened. Compose moves the focus to
// the page a few times as the popup's elements go, so this keeps at it for a second, unless the
// focus moves somewhere else.
private fun restoreFocus(root: JsAny, opener: JsAny?): Unit = js(
    """{
    if (!opener || opener.el === document.body || opener.el.tagName === 'CANVAS') return;
    const find = () => opener.el.isConnected ? opener.el : [...root.querySelectorAll('[tabindex]')].find((e) => {
        const r = e.getBoundingClientRect();
        return Math.abs(r.x - opener.x) < 2 && Math.abs(r.y - opener.y) < 2 && e.getAttribute('aria-label') === opener.label; });
    const atClose = globalThis.deepActive();
    let restored = null;
    let tries = 20;
    const step = () => {
        const active = globalThis.deepActive();
        const lost = !active || active === document.body || active.tagName === 'CANVAS' || !active.isConnected;
        if (lost) { restored = find(); if (restored) restored.focus({ preventScroll: true }); }
        else if (active !== atClose && active !== restored) return;
        if (--tries > 0) setTimeout(step, 50);
    };
    step();
    }""",
)

private fun deepActiveJs(): Unit = js(
    """globalThis.deepActive = globalThis.deepActive || (() => {
        let e = document.activeElement;
        while (e && e.shadowRoot && e.shadowRoot.activeElement) e = e.shadowRoot.activeElement;
        return e; })""",
)
