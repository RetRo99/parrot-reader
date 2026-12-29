package com.retro99.onboarding.domain.guide

/** A coach mark points at one control; a line sits in a slot of its screen (hand-off, "Pattern, and why"). */
enum class TipKind { Mark, Line }

/**
 * What a tip's condition can read. [n] counts every event for this install (kept on disk); [session] counts the same
 * events since the app started (not kept), for `pl-sleep`.
 */
data class TipContext(
    val n: Map<String, Int> = emptyMap(),
    val session: Map<String, Int> = emptyMap(),
    val voiceReady: Boolean = false,
    val playing: Boolean = false,
    val readerPlaybackReady: Boolean = false,
    val readerControlsPersistent: Boolean = false,
) {
    fun n(event: String): Int = n[event] ?: 0
    fun session(event: String): Int = session[event] ?: 0
}

/**
 * One tip of the registry, exactly the hand-off's hint table. [anchor] is the id of the control (a mark) or of the
 * slot (a line, which uses its own id). [on] are the events that may show it, [doneOn] the events that mean the reader
 * already knows it; [condition] is the extra rule on the counters.
 */
class Tip(
    val id: String,
    val screen: String,
    val kind: TipKind,
    anchor: String?,
    val on: List<String>,
    val doneOn: List<String>,
    val condition: (TipContext) -> Boolean = { true },
) {
    val anchor: String = anchor ?: id
    val usesInlinePlayerNote: Boolean get() = id == "pl-speed" || id == "pl-voice" || id == "pl-sleep"
}

/** The 16 tips. Order matters: the first eligible tip for an event wins. */
object GuideRegistry {
    val all: List<Tip> = listOf(
        // Library
        Tip("lib-open", "library", TipKind.Mark, "continue", listOf("enter:library"), listOf("open:book")) { it.n("open:book") == 0 },
        Tip("lib-voice", "library", TipKind.Mark, "voice-card", listOf("voice:ready", "enter:library"), listOf("play", "listen")) {
            it.voiceReady && it.n("open:book") >= 1
        },
        Tip("lib-add", "library", TipKind.Mark, "add", listOf("enter:library"), listOf("menu:add")) { it.n("enter:library") >= 2 },
        Tip("lib-connect", "library", TipKind.Mark, "connect-row", listOf("menu:add"), listOf("enter:connect")),
        // Reader
        Tip("rd-zones", "reader", TipKind.Line, null, listOf("enter:reader"), listOf("controls:toggled", "page")),
        Tip("rd-toc", "reader", TipKind.Mark, "toc", listOf("controls"), listOf("toc")),
        Tip("rd-look", "reader", TipKind.Mark, "look", listOf("controls"), listOf("look")) { it.n("controls") >= 2 },
        Tip("rd-highlight", "reader", TipKind.Line, null, listOf("page"), listOf("highlight")) { it.n("page") >= 2 },
        Tip("rd-listen", "reader", TipKind.Mark, "listen", listOf("controls", "reader:playback-ready"), listOf("listen", "play")) {
            it.readerPlaybackReady && (it.readerControlsPersistent || it.n("controls:toggled") >= 3)
        },
        // Player (wired in part 2)
        Tip("pl-play", "player", TipKind.Mark, "play", listOf("enter:player"), listOf("play")) { !it.playing },
        Tip("pl-follow", "player", TipKind.Line, null, listOf("sentence"), listOf("jump")) { it.n("sentence") >= 2 },
        Tip("pl-back", "player", TipKind.Mark, "back", listOf("pause"), listOf("back")),
        Tip("pl-speed", "player", TipKind.Mark, "speed", listOf("play"), listOf("speed")) { it.n("play") >= 2 },
        Tip("pl-voice", "player", TipKind.Mark, "voice", listOf("play"), listOf("voice")) { it.n("play") >= 3 },
        Tip("pl-sleep", "player", TipKind.Mark, "sleep", listOf("sentence"), listOf("sleep")) { it.session("sentence") >= 8 },
        // Books > Connect (wired in part 2)
        Tip("cn-done", "connect", TipKind.Line, null, listOf("connected"), emptyList()),
    )

    val ids: Set<String> = all.map { it.id }.toSet()
    fun byId(id: String): Tip? = all.firstOrNull { it.id == id }

    /** An upgraded install already knows the app: every tip starts as seen (owner), "Show all tips again" brings them back. */
    val knownByUpgradedInstall: List<String> get() = all.map { it.id }
}
