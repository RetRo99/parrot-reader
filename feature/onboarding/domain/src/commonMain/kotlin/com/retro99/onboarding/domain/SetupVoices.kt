package com.retro99.onboarding.domain

import com.retro99.base.bookLanguageCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The two neural voice engines setup can offer. Setup never shows these names; they decide the pack and the terms. */
enum class VoiceEngine {
    Kokoro,
    Supertonic,
    ;

    /** Supertonic's model licence asks for an accepted summary before its pack downloads; Kokoro's (Apache-2.0) does not. */
    val needsTerms: Boolean get() = this == Supertonic
}

/** Where a picked voice came from on the voice step; analytics only. */
enum class VoiceSource(val id: String) { Recommended("recommended"), Shortlist("shortlist"), All("all") }

/** [id] is canonical (see [VoiceId.fromId]); [name] and [details] are the reader's own words for the voice. */
data class SetupVoice(val id: VoiceId, val engine: VoiceEngine, val name: String, val details: String, val languages: Set<String>? = null)

/** The voice's name as the reader names it: the picker's label without its bracket ("Elliot (male)" is "Elliot"). The one name function. */
fun voiceLabel(ttsName: String): String = ttsName.substringBefore(" (")

/** The one plain line under a name ("US · Female"); null when the label carries no bracket. */
fun voiceDetails(ttsName: String): String? {
    val raw = ttsName.substringAfter(" (", "").substringBeforeLast(')').trim()
    if (raw.isEmpty()) return null
    val parts = raw.split(' ')
    val type = parts.last().replaceFirstChar { it.uppercase() }
    val region = parts.dropLast(1).joinToString(" ")
    return listOf(region, type).filter { it.isNotBlank() }.joinToString(" · ")
}

/**
 * Every voice of both engines with the reader's names. A reader test pins that the ids and names match the reader's own lists
 * (`KOKORO_VOICES`, `SUPERTONIC_VOICES`), so this table cannot drift.
 */
object SetupVoiceCatalog {
    private val kokoroNames = listOf(
        3 to "Heart (US female)", 0 to "Alloy (US female)", 1 to "Aoede (US female)", 2 to "Bella (US female)",
        4 to "Jessica (US female)", 5 to "Kore (US female)", 6 to "Nicole (US female)", 7 to "Nova (US female)",
        8 to "River (US female)", 9 to "Sarah (US female)", 10 to "Sky (US female)", 11 to "Adam (US male)",
        12 to "Echo (US male)", 13 to "Eric (US male)", 14 to "Fenrir (US male)", 15 to "Liam (US male)",
        16 to "Michael (US male)", 17 to "Onyx (US male)", 18 to "Puck (US male)", 19 to "Santa (US male)",
        20 to "Alice (UK female)", 21 to "Emma (UK female)", 22 to "Isabella (UK female)", 23 to "Lily (UK female)",
        24 to "Daniel (UK male)", 25 to "Fable (UK male)", 26 to "George (UK male)", 27 to "Lewis (UK male)",
    )
    private val supertonicNames = listOf(
        "Ivy (female)", "Maya (female)", "Clara (female)", "Ruby (female)", "Willa (female)",
        "Owen (male)", "Hugo (male)", "Felix (male)", "Jasper (male)", "Elliot (male)",
    )

    /** The codes Supertonic speaks, as the reader's list minus Slovenian (its Slovenian voice is off for 1.0). A reader test pins this. */
    val supertonicLanguages: Set<String> = setOf(
        "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu",
        "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sv", "tr", "uk", "vi",
    )

    val all: List<SetupVoice> by lazy {
        val kokoro = kokoroNames.map { (n, label) -> make(VoiceEngine.Kokoro, "kokoro:$n", label) }
        // The reader's Supertonic labels carry no accent; its English voices are US, so every card says "US · Male" like Kokoro's.
        val supertonic = supertonicNames.mapIndexed { n, label -> make(VoiceEngine.Supertonic, "supertonic:$n", label.replace(" (", " (US ")) }
        kokoro + supertonic
    }

    private fun make(engine: VoiceEngine, readerId: String, label: String): SetupVoice {
        val legacy = listOf("ava" to "kokoro:3", "theo" to "kokoro:16", "mira" to "kokoro:7").firstOrNull { it.second == readerId }?.first
        return SetupVoice(VoiceId(legacy ?: readerId), engine, voiceLabel(label), voiceDetails(label).orEmpty())
    }

    private val byReaderId: Map<String, SetupVoice> by lazy { all.associateBy { it.id.readerId } }

    fun find(readerId: String): SetupVoice? = byReaderId[readerId]

    /** The voices of [engines] that speak [language] (a book's tag; null is English). Kokoro speaks English only. */
    fun forLanguage(language: String?, engines: Set<VoiceEngine>): List<SetupVoice> {
        val code = if (language == null) "en" else bookLanguageCode(language) ?: return emptyList()
        return all.filter { v ->
            v.engine in engines && when (v.engine) {
                VoiceEngine.Kokoro -> code == "en"
                VoiceEngine.Supertonic -> code in supertonicLanguages
            }
        }
    }
}

/** The recommended voice and the shortlist, as a remote config or the built-in fallback names them (reader voice ids). */
data class SetupVoiceConfig(val recommended: String?, val shortlist: List<String>?) {
    companion object {
        /** Supertonic Elliot (M5), then Heart and Michael: what ships when nothing remote says otherwise. */
        val BuiltIn = SetupVoiceConfig("supertonic:9", listOf("kokoro:3", "kokoro:16"))
    }
}

/** What the voice step shows before "All voices": one recommended voice, then [SHORTLIST_SIZE] more. */
data class SetupVoiceChoices(val recommended: SetupVoice, val shortlist: List<SetupVoice>) {
    companion object {
        const val SHORTLIST_SIZE = 2
    }
}

/** All voices' order: the recommended voice, then the shortlist, then the rest as listed. */
fun SetupVoiceChoices.inSheetOrder(all: List<SetupVoice>): List<SetupVoice> = (listOf(recommended) + shortlist + all).distinct()

/**
 * [remote] chooses where it names a voice the platform and the book offer ([available]); everything else (nothing remote, an unknown
 * id, a voice this platform lacks) falls back to [SetupVoiceConfig.BuiltIn], then to whatever is available, with no error.
 * Null only when nothing is available.
 */
fun resolveSetupVoices(remote: SetupVoiceConfig?, available: List<SetupVoice>): SetupVoiceChoices? {
    fun find(id: String?) = id?.let { wanted -> available.firstOrNull { it.id.readerId == wanted } }
    val builtIn = SetupVoiceConfig.BuiltIn
    val recommended = find(remote?.recommended) ?: find(builtIn.recommended) ?: available.firstOrNull() ?: return null
    val order = remote?.shortlist.orEmpty() + builtIn.shortlist.orEmpty() + available.map { it.id.readerId }
    val shortlist = order.mapNotNull(::find).filter { it != recommended }.distinct().take(SetupVoiceChoices.SHORTLIST_SIZE)
    return SetupVoiceChoices(recommended, shortlist)
}

/**
 * Using a voice on the voice step ("Use <voice>"): a voice whose engine needs accepted terms waits as [pending] (the terms sheet shows);
 * [accept] records the terms and starts its download, [decline] drops the sheet: the choice stays, nothing downloads and it is not asked again.
 */
class VoiceChoiceFlow(
    private val controller: OnboardingController,
    private val termsAccepted: (VoiceEngine) -> Boolean,
    private val acceptTerms: (VoiceEngine) -> Unit,
    /** A pack that would download over mobile data asks first; nothing is saved or started until the person chooses. */
    private val asksMobileData: suspend (VoiceId) -> Boolean = { false },
) {
    data class Pending(val voice: VoiceId)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pendingState: StateFlow<Pending?> get() = _pending
    val pending: Pending? get() = _pending.value

    /** Tapping a voice selects it, nothing more: no terms, no download. */
    fun pick(voice: VoiceId, source: VoiceSource) = controller.chooseVoice(voice, source)

    private val _mobile = MutableStateFlow<VoiceId?>(null)
    val mobileState: StateFlow<VoiceId?> get() = _mobile
    val mobilePending: VoiceId? get() = _mobile.value

    private var askedFor: VoiceId? = null

    /** Terms are settled: ask about mobile data (false, nothing saved) or commit and start (true). */
    private suspend fun proceed(voice: VoiceId): Boolean {
        if (asksMobileData(voice)) { _mobile.value = voice; return false }
        controller.commitVoice()
        return true
    }

    /** "Download now": the voice is committed and starts; the caller allows mobile data and goes on. */
    fun downloadNow() = settleMobile()

    /** "Wait for Wi-Fi": the voice is committed as wanted; it downloads when Wi-Fi is there. The caller goes on. */
    fun waitForWifi() = settleMobile()

    /** The question was closed: the step stays as it was, nothing saved. */
    fun dismissMobile() { _mobile.value = null }

    private fun settleMobile() { _mobile.value = null; controller.commitVoice() }

    /**
     * "Use [voice]": starts its download, and true when setup may go on. Unaccepted terms are asked for once (the terms sheet, answer no, false);
     * after a decline setup goes on with the same voice, kept but not downloaded: it never switches to another voice on its own.
     */
    suspend fun commit(voice: VoiceId): Boolean {
        if (voice.engine.needsTerms && !termsAccepted(voice.engine)) {
            if (askedFor == voice) return true
            askedFor = voice
            _pending.value = Pending(voice)
            return false
        }
        return proceed(voice)
    }

    /** Terms accepted: true when setup may go on (false: the mobile data question is up). */
    suspend fun accept(): Boolean {
        val p = _pending.value ?: return false
        _pending.value = null
        acceptTerms(p.voice.engine)
        return proceed(p.voice)
    }

    fun decline() {
        _pending.value = null
    }
}

/** The check seven days after setup: did the person keep the voice they set up with. */
object VoiceRetention {
    const val AFTER_MS = 7L * 24 * 60 * 60 * 1000

    /** Due once, [AFTER_MS] after a finished setup that chose a voice, while the reader still uses that voice ([readerVoiceId]). */
    fun due(state: OnboardingState, nowMs: Long, readerVoiceId: String?): Boolean {
        val at = state.finishedAtMs ?: return false
        if (!state.finished || state.skipped || state.voiceRetentionSent) return false
        if (nowMs - at < AFTER_MS) return false
        return VoiceId.fromId(readerVoiceId) == state.voice
    }
}

/** Runs [VoiceRetention] against the saved setup; sends [VoiceStillUsed7d][OnboardingEvent.VoiceStillUsed7d] once and records that it did. */
class VoiceRetentionCheck(
    private val store: OnboardingStore,
    private val now: () -> Long,
    private val readerVoiceId: suspend () -> String?,
    private val emit: (OnboardingEvent) -> Unit,
) {
    suspend fun run() {
        val saved = store.loadSaved() ?: return
        if (saved.voiceRetentionSent || !saved.finished) return
        if (!VoiceRetention.due(saved, now(), readerVoiceId())) return
        store.save(saved.copy(voiceRetentionSent = true))
        emit(OnboardingEvent.VoiceStillUsed7d(saved.voice))
    }
}

