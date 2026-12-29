package com.retro99.onboarding.domain

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToInt

/** What a fresh install starts from (spec 3: "detected" and "generated" defaults). */
data class OnboardingDefaults(
    val detectedMode: ModeChoice,
    val newInstallId: () -> String,
    val variantFor: (installId: String) -> Variant,
    val variantOverride: Variant? = null,
    /** The voice a fresh install starts on (the recommended one); a saved voice wins. */
    val voice: VoiceId = VoiceId.Ava,
)

/**
 * The state in one JSON string under [PreferencesKey.OnboardingState]. Each field is read on its own, so an
 * unknown or old value resets only that field to its default.
 */
class OnboardingStore(private val prefs: Preferences) {
    fun load(defaults: OnboardingDefaults): OnboardingState {
        val obj = prefs.getStringOrNull(PreferencesKey.OnboardingState)
            ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?: JsonObject(emptyMap())
        val installId = obj.str("installId")?.takeIf { it.isNotBlank() } ?: defaults.newInstallId()
        val variant = defaults.variantOverride ?: Variant.fromId(obj.str("variant")) ?: defaults.variantFor(installId)
        val bookChosen = obj.bool("bookChosen") ?: false
        val savedTheme = OnboardingTheme.fromId(obj.str("theme"))
        val downloads = (obj["voiceDownloads"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            val voice = VoiceId.fromId(key) ?: return@mapNotNull null
            val state = decodeDownload(value as? JsonObject) ?: return@mapNotNull null
            voice to state
        }.toMap()
        return OnboardingState(
            stepId = StepId.fromSaved(obj.str("stepId")) ?: StepId.Welcome,
            seen = obj.steps("seen"),
            returnTo = StepId.fromSaved(obj.str("returnTo")),
            theme = savedTheme ?: defaults.detectedMode.theme,
            modeReason = if (savedTheme == null) defaults.detectedMode.reason
            else ModeReason.fromId(obj.str("modeReason")) ?: ModeReason.User,
            book = if (!bookChosen) variant else Variant.fromId(obj.str("book")),
            bookChosen = bookChosen,
            voice = VoiceId.fromId(obj.str("voice")) ?: defaults.voice,
            speed = obj.float("speed")?.let(::snapSpeed) ?: OnboardingState.DEFAULT_SPEED,
            textSize = obj.int("textSize")?.let(::snapTextSize) ?: OnboardingState.DEFAULT_TEXT_SIZE,
            plan = obj.str("plan"),
            skipped = obj.bool("skipped") ?: false,
            finished = obj.bool("finished") ?: false,
            tipsSeen = obj.steps("tipsSeen"),
            installId = installId,
            variant = variant,
            voiceDownloads = downloads,
            starterPending = obj.bool("starterPending") ?: false,
            finishedAtMs = obj.long("finishedAtMs"),
            voiceRetentionSent = obj.bool("voiceRetentionSent") ?: false,
            ownBook = (obj["ownBook"] as? JsonObject)?.let { o ->
                val title = o.str("title")?.takeIf { it.isNotBlank() } ?: return@let null
                OwnBook(o.str("libraryBookId"), title, o.str("fileName") ?: title, o.long("sizeBytes"))
            },
        )
    }

    /** The saved setup as it is, or null unless a real one is saved (nothing is made up). */
    fun loadSaved(): OnboardingState? = savedObject()?.let {
        load(OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "saved" }, { Variant.Fr }))
    }

    /**
     * The saved `finished` flag, or null unless a real setup is saved: parsable JSON with a boolean `finished` and a
     * known `stepId`. Anything else counts as no saved state (the gate's input).
     */
    fun peekFinished(): Boolean? {
        val obj = prefs.getStringOrNull(PreferencesKey.OnboardingState)
            ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return null
        if (StepId.fromSaved(obj.str("stepId")) == null) return null
        return obj.bool("finished")
    }

    private fun savedObject(): JsonObject? =
        prefs.getStringOrNull(PreferencesKey.OnboardingState)
            ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?.takeIf { StepId.fromSaved(it.str("stepId")) != null }

    /** What the tip cards need, or null unless a real setup is saved (an install that never saw setup has none). */
    fun peekTips(): TipsSnapshot? = savedObject()?.let {
        TipsSnapshot(it.bool("finished") ?: false, it.bool("skipped") ?: false, it.steps("tipsSeen"), Variant.fromId(it.str("variant")))
    }

    /** Patches only `tipsSeen` of the saved setup, so nothing else is touched; no saved setup saves nothing. */
    fun markTipSeen(tip: StepId) {
        val obj = savedObject() ?: return
        val seen = obj.steps("tipsSeen")
        if (tip !in OnboardingTips.all || tip in seen) return
        val patched = JsonObject(obj + ("tipsSeen" to JsonArray((seen + tip).map { JsonPrimitive(it.id) })))
        prefs.putString(PreferencesKey.OnboardingState, patched.toString())
    }

    /**
     * Setup is over without its steps: a returning user signed in to Parrot Cloud from the start chooser, or a book was
     * opened from another app during setup (QA-BUG-NEW-setup-open-1). Patches the saved
     * setup (or writes one) so `finished` is true; nothing else saved is touched.
     */
    fun markFinishedWithoutSteps(nowMs: Long) {
        val obj = savedObject() ?: JsonObject(mapOf("stepId" to JsonPrimitive(StepId.Welcome.id)))
        if (obj.bool("finished") == true) return
        val patched = JsonObject(obj + mapOf("finished" to JsonPrimitive(true), "finishedAtMs" to JsonPrimitive(nowMs)))
        prefs.putString(PreferencesKey.OnboardingState, patched.toString())
    }

    fun save(state: OnboardingState) {
        val json = buildJsonObject {
            put("stepId", state.stepId.id)
            put("seen", JsonArray(state.seen.map { JsonPrimitive(it.id) }))
            put("returnTo", state.returnTo?.id)
            put("theme", state.theme.id)
            put("modeReason", state.modeReason.id)
            put("book", state.book?.id)
            put("bookChosen", state.bookChosen)
            put("voice", state.voice.id)
            put("speed", state.speed)
            put("textSize", state.textSize)
            put("plan", state.plan)
            put("skipped", state.skipped)
            put("finished", state.finished)
            put("starterPending", state.starterPending)
            put("finishedAtMs", state.finishedAtMs)
            put("voiceRetentionSent", state.voiceRetentionSent)
            state.ownBook?.let { b ->
                putJsonObject("ownBook") { put("libraryBookId", b.libraryBookId); put("title", b.title); put("fileName", b.fileName); put("sizeBytes", b.sizeBytes) }
            }
            put("tipsSeen", JsonArray(state.tipsSeen.map { JsonPrimitive(it.id) }))
            put("installId", state.installId)
            put("variant", state.variant.id)
            putJsonObject("voiceDownloads") {
                state.voiceDownloads.forEach { (voice, d) -> put(voice.id, encodeDownload(d)) }
            }
        }
        prefs.putString(PreferencesKey.OnboardingState, json.toString())
    }

    private fun encodeDownload(d: VoiceDownloadState): JsonObject = buildJsonObject {
        when (d) {
            VoiceDownloadState.Idle -> put("state", "idle")
            is VoiceDownloadState.Downloading -> { put("state", "downloading"); put("bytes", d.bytes) }
            VoiceDownloadState.Done -> put("state", "done")
            VoiceDownloadState.Failed -> put("state", "failed")
        }
    }

    private fun decodeDownload(o: JsonObject?): VoiceDownloadState? = when (o?.str("state")) {
        "idle" -> VoiceDownloadState.Idle
        "downloading" -> VoiceDownloadState.Downloading((o.long("bytes") ?: 0L).coerceAtLeast(0L))
        "done" -> VoiceDownloadState.Done
        "failed" -> VoiceDownloadState.Failed
        else -> null
    }
}

fun snapSpeed(v: Float): Float = ((v.coerceIn(OnboardingState.MIN_SPEED, OnboardingState.MAX_SPEED) * 4).roundToInt()) / 4f

/** Steps of 2 from the minimum; an odd value rounds down. */
fun snapTextSize(v: Int): Int {
    val c = v.coerceIn(OnboardingState.MIN_TEXT_SIZE, OnboardingState.MAX_TEXT_SIZE)
    return OnboardingState.MIN_TEXT_SIZE + (c - OnboardingState.MIN_TEXT_SIZE) / 2 * 2
}

private fun JsonObject.prim(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
private fun JsonObject.str(key: String) = prim(key)?.contentOrNull
private fun JsonObject.bool(key: String) = prim(key)?.booleanOrNull
private fun JsonObject.int(key: String) = prim(key)?.intOrNull
private fun JsonObject.long(key: String) = prim(key)?.longOrNull
private fun JsonObject.float(key: String) = prim(key)?.floatOrNull
private fun JsonObject.steps(key: String): List<StepId> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { e: JsonElement -> StepId.fromId((e as? JsonPrimitive)?.contentOrNull) }
