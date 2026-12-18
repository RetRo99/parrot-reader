package com.retro99.onboarding.domain.guide

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** How a tip came to be seen (hand-off, "Seen and reset"). */
enum class Seen(val id: String) {
    Shown("shown"), Dismissed("dismissed"), DidIt("did-it");

    companion object { fun fromId(id: String?): Seen? = entries.firstOrNull { it.id == id } }
}

/** Why a tip went away: `tip_dismissed.how`. */
enum class DismissHow(val id: String) {
    GotIt("got_it"), Close("close"), Esc("esc"), DidIt("did_it"), TipsOff("tips_off"), LeftScreen("left_screen"), Tap("tap"), Reset("reset")
}

/** `{ tipsOn, seen, n }`, per install. */
data class GuideState(
    val tipsOn: Boolean = true,
    val seen: Map<String, Seen> = emptyMap(),
    val n: Map<String, Int> = emptyMap(),
    /** Times a tip's control vanished under it (QA-BUG-2710); more than none sorts it first, at three it is given up. */
    val lost: Map<String, Int> = emptyMap(),
)

/** Day, Night or E-ink, and the layout class: the `mode` and `platform` of the analytics events. */
enum class GuideMode(val id: String) { Night("night"), Day("day"), Eink("eink") }
enum class GuidePlatform(val id: String) { Phone("phone"), Land("land"), Tablet("tablet"), Desktop("desktop") }
data class GuideEnv(val mode: GuideMode = GuideMode.Day, val platform: GuidePlatform = GuidePlatform.Phone) {
    val eink: Boolean get() = mode == GuideMode.Eink
}

/** The guide's state in one JSON string under [PreferencesKey.FirstTimeGuide]. Never synced; a broken value reads as the default. */
class GuideStore(private val prefs: Preferences) {
    fun exists(): Boolean = prefs.getStringOrNull(PreferencesKey.FirstTimeGuide) != null

    fun load(): GuideState {
        val obj = prefs.getStringOrNull(PreferencesKey.FirstTimeGuide)
            ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return GuideState()
        val seen = (obj["seen"] as? JsonObject).orEmpty().mapNotNull { (id, v) ->
            if (id !in GuideRegistry.ids) null else Seen.fromId((v as? JsonPrimitive)?.contentOrNull)?.let { id to it }
        }.toMap()
        val n = (obj["n"] as? JsonObject).orEmpty().mapNotNull { (event, v) ->
            ((v as? JsonPrimitive)?.intOrNull)?.takeIf { it >= 0 }?.let { event to it }
        }.toMap()
        val lost = (obj["lost"] as? JsonObject).orEmpty().mapNotNull { (id, v) ->
            ((v as? JsonPrimitive)?.intOrNull)?.takeIf { it > 0 && id in GuideRegistry.ids }?.let { id to it }
        }.toMap()
        return GuideState(tipsOn = (obj["tipsOn"] as? JsonPrimitive)?.booleanOrNull ?: true, seen = seen, n = n, lost = lost)
    }

    fun save(state: GuideState) {
        val json = buildJsonObject {
            put("tipsOn", state.tipsOn)
            putJsonObject("seen") { state.seen.forEach { (id, how) -> put(id, how.id) } }
            putJsonObject("n") { state.n.forEach { (event, count) -> put(event, count) } }
            if (state.lost.isNotEmpty()) putJsonObject("lost") { state.lost.forEach { (id, count) -> put(id, count) } }
        }
        prefs.putString(PreferencesKey.FirstTimeGuide, json.toString())
    }

    /**
     * Runs once per install, at the first launch of a version that has the guide, before anything can have used it: an
     * install that already looks used has met the Library and reader basics, so those tips start as seen; a new
     * install starts empty. Returns whether it wrote.
     */
    fun initOnce(installLooksUsed: Boolean): Boolean {
        if (exists()) return false
        save(GuideState(seen = if (installLooksUsed) GuideRegistry.knownByUpgradedInstall.associateWith { Seen.DidIt } else emptyMap()))
        return true
    }
}
