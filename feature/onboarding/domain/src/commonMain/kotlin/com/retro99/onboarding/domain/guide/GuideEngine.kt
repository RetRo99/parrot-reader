package com.retro99.onboarding.domain.guide

import com.retro99.analytics.api.Analytics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The tip on screen and the event that brought it. */
data class ActiveTip(val tip: Tip, val trigger: String)

/**
 * Rules 1 to 6 of the hand-off. Call from one thread (the main thread in the app). A tip shows [showDelayMs] after
 * its event (none on E-ink), only one at a time and never queued; it counts as seen the moment it shows.
 */
class GuideEngine(
    private val store: GuideStore,
    private val analytics: Analytics,
    private val scope: CoroutineScope,
    private val showDelayMs: Long = 450L,
    private val anchorWaitMs: Long = 1000L,
) {
    private var state = store.load()
    private var loaded = store.exists()
    private val session = mutableMapOf<String, Int>()
    private val anchors = MutableStateFlow<Set<String>>(emptySet())
    private var voiceReady = false
    private var readerPlaybackReady = false
    private var readerControlsPersistent = false
    private var playing = false
    private var env = GuideEnv()
    private var pending: Job? = null
    /** One player tip per app session, so a new listener is not interrupted six times in a few minutes. */
    private var playerTipShown = false

    private val _current = MutableStateFlow<ActiveTip?>(null)
    private val _tipsOn = MutableStateFlow(state.tipsOn)
    private val _seenCount = MutableStateFlow(state.seen.size)
    val current: StateFlow<ActiveTip?> get() = _current.asStateFlow()
    val tipsOn: StateFlow<Boolean> get() { sync(); return _tipsOn.asStateFlow() }
    val seenCount: StateFlow<Int> get() { sync(); return _seenCount.asStateFlow() }

    /** The store can be written (first-launch upgrade check) after this engine was built: take it in once, before anything is read or saved. */
    private fun sync() {
        if (loaded || !store.exists()) return
        loaded = true
        state = store.load()
        _tipsOn.value = state.tipsOn
        _seenCount.value = state.seen.size
    }

    private fun context() = TipContext(state.n, session, voiceReady, playing, readerPlaybackReady, readerControlsPersistent)

    private fun commit(next: GuideState) {
        state = next
        store.save(next)
        _tipsOn.value = next.tipsOn
        _seenCount.value = next.seen.size
    }

    fun setAnchors(ids: Set<String>) {
        anchors.value = ids
        _current.value?.takeUnless { hasAnchors(it.tip, ids, showing = true) }?.let { close(DismissHow.LeftScreen) }
    }

    fun setVoiceReady(ready: Boolean) { voiceReady = ready }
    fun setReaderPlaybackReady(ready: Boolean, controlsPersistent: Boolean = false) {
        if (readerPlaybackReady == ready && readerControlsPersistent == controlsPersistent) return
        readerPlaybackReady = ready
        readerControlsPersistent = controlsPersistent
        if (ready) event("reader:playback-ready")
    }

    fun setPlaying(playing: Boolean) { this.playing = playing }
    fun setEnv(env: GuideEnv) {
        this.env = env
        setAnchors(anchors.value)
    }

    fun event(name: String) {
        sync()
        session[name] = (session[name] ?: 0) + 1
        commit(state.copy(n = state.n + (name to ((state.n[name] ?: 0) + 1))))
        GuideRegistry.all.filter { name in it.doneOn }.forEach { tip ->
            if (_current.value?.tip == tip) close(DismissHow.DidIt)
            else if (tip.id !in state.seen) {
                commit(state.copy(seen = state.seen + (tip.id to Seen.DidIt)))
                analytics.logEvent(GuideAnalytics.skipped(tip))
            }
        }
        if (!state.tipsOn || GuideRegistry.all.none { name in it.on }) return
        // One tip at a time, but the trigger is not lost: it is looked at again if that tip leaves with its screen (QA-BUG-2672).
        if (_current.value != null) { if (name !in during) during += name; return }
        // A tip already waiting out its delay keeps its place; this trigger is looked at when that one resolves.
        if (pending?.isActive == true) { if (name !in waiting) waiting += name; return }
        schedule(name)
    }

    private val waiting = mutableListOf<String>()
    private val during = mutableListOf<String>()

    private fun schedule(name: String) {
        pending = scope.launch {
            try {
                if (!env.eink && showDelayMs > 0) delay(showDelayMs)
                val tip = eligible(name).firstOrNull()
                    ?: if (candidates(name).isEmpty()) null else withTimeoutOrNull(anchorWaitMs) { anchors.first { eligible(name).isNotEmpty() }; eligible(name).firstOrNull() }
                if (tip != null && _current.value == null && state.tipsOn) show(tip, name)
            } finally {
                // Resolved (shown or given up): look at the events that arrived meanwhile.
                val next = waiting.removeFirstOrNull()
                if (next != null && _current.value == null && state.tipsOn) schedule(next) else waiting.clear()
            }
        }
    }

    /** Tips this trigger could show, whether or not their control is on screen yet. */
    private fun candidates(trigger: String): List<Tip> {
        val ctx = context()
        return GuideRegistry.all.filter { it.id !in state.seen && it.condition(ctx) && trigger in it.on && !(playerTipShown && it.screen == "player") }
            .sortedBy { it.id !in state.lost }
    }

    private fun hasAnchors(tip: Tip, ids: Set<String>, showing: Boolean = false): Boolean {
        val inline = tip.usesInlinePlayerNote && (env.platform == GuidePlatform.Phone || env.platform == GuidePlatform.Land)
        if (!inline) return tip.anchor in ids
        // Once open, scrolling the settings may hide the highlighted control while the transport stays pinned.
        return "play" in ids && "player-inline" in ids && (showing || tip.anchor in ids)
    }

    private fun eligible(trigger: String): List<Tip> = candidates(trigger).filter { hasAnchors(it, anchors.value) }

    private fun show(tip: Tip, trigger: String) {
        commit(state.copy(seen = state.seen + (tip.id to Seen.Shown)))
        during.clear()
        if (tip.screen == "player") playerTipShown = true
        _current.value = ActiveTip(tip, trigger)
        analytics.logEvent(GuideAnalytics.shown(tip, trigger, env))
    }

    private fun close(how: DismissHow) {
        val active = _current.value ?: return
        _current.value = null
        if (how == DismissHow.LeftScreen) {
            // Its control went away before the person answered: not seen, and it comes back first, up to MAX_LOSSES times (QA-BUG-2710).
            val losses = (state.lost[active.tip.id] ?: 0) + 1
            if (active.tip.screen == "player") playerTipShown = false
            commit(
                if (losses >= MAX_LOSSES) state.copy(seen = state.seen + (active.tip.id to Seen.Dismissed), lost = state.lost - active.tip.id)
                else state.copy(seen = state.seen - active.tip.id, lost = state.lost + (active.tip.id to losses)),
            )
            analytics.logEvent(GuideAnalytics.dismissed(active.tip, how))
        } else {
            val seen = when (how) {
                DismissHow.DidIt -> Seen.DidIt
                DismissHow.GotIt, DismissHow.Close, DismissHow.Esc, DismissHow.Tap -> Seen.Dismissed
                else -> state.seen[active.tip.id] ?: Seen.Shown
            }
            commit(state.copy(seen = state.seen + (active.tip.id to seen)))
            analytics.logEvent(GuideAnalytics.dismissed(active.tip, how))
        }
        // The tip went because its screen changed, not because the person answered it: what fired meanwhile still counts.
        val missed = during.toList().also { during.clear() }
        if (how == DismissHow.LeftScreen && state.tipsOn) missed.forEach { if (it !in waiting) waiting += it }
        if (how == DismissHow.LeftScreen && state.tipsOn && pending?.isActive != true) waiting.removeFirstOrNull()?.let { schedule(it) }
        if (how != DismissHow.Reset && how != DismissHow.TipsOff && state.tipsOn &&
            readerControlsPersistent && eligible("reader:playback-ready").isNotEmpty()
        ) {
            // A persistent toolbar has no next reveal to retry Listen after earlier guidance.
            val trigger = "reader:playback-ready"
            if (pending?.isActive != true) schedule(trigger)
            else if (trigger !in waiting) waiting += trigger
        }
    }

    fun dismiss(how: DismissHow) = close(how)

    /** A tap on the page that settled the bars dismisses only the coach mark the bars carry, never a one-line hint. */
    fun dismissMarkByTap() { if (_current.value?.tip?.kind == TipKind.Mark) close(DismissHow.Tap) }

    fun setTipsOn(on: Boolean, source: String) {
        sync()
        if (on == state.tipsOn) return
        waiting.clear(); during.clear(); pending?.cancel()
        close(if (on) DismissHow.Reset else DismissHow.TipsOff)
        commit(state.copy(tipsOn = on))
        analytics.logEvent(GuideAnalytics.toggled(on, source))
    }

    fun turnOffFromTip() = setTipsOn(false, "hint")

    fun reset(screen: String) {
        sync()
        waiting.clear(); during.clear(); pending?.cancel()
        close(DismissHow.Reset)
        playerTipShown = false
        commit(GuideState())
        analytics.logEvent(GuideAnalytics.reset(screen, env))
    }

    /** True while the engine means to teach [id] itself (tips on, not yet seen). */
    fun willTeach(id: String): Boolean { sync(); return state.tipsOn && id !in state.seen }

    private companion object { const val MAX_LOSSES = 3 }
}
