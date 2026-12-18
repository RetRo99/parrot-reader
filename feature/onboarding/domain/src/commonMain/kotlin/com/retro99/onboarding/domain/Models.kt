package com.retro99.onboarding.domain

/** Every screen id of spec 2. The id (never the position) is what gets saved. */
enum class StepId(val id: String, val isMain: Boolean = false, val isTip: Boolean = false) {
    Welcome("welcome", isMain = true),
    Book("book", isMain = true),
    Voice("voice", isMain = true),
    Look("look", isMain = true),
    Plan("plan", isMain = true),
    Done("done", isMain = true),
    Notes("notes", isTip = true),
    Tour("tour", isTip = true),
    Cloud("cloud", isTip = true),
    Home("home"),
    ;

    companion object {
        fun fromId(id: String?): StepId? = entries.firstOrNull { it.id == id }

        /** Steps a saved setup may still name after they were removed, and where each resumes (R7: Try listening merged into Voice and speed). */
        private val removed = mapOf("listen" to Book)

        /** A saved current step: a removed id resumes on its replacement. */
        fun fromSaved(id: String?): StepId? = fromId(id) ?: removed[id]
    }
}

enum class OnboardingTheme(val id: String) {
    Night("night"), Day("day"), Eink("eink");

    companion object {
        fun fromId(id: String?): OnboardingTheme? = entries.firstOrNull { it.id == id }
    }
}

enum class ModeReason(val id: String) {
    Device("device"), System("system"), User("user");

    companion object {
        fun fromId(id: String?): ModeReason? = entries.firstOrNull { it.id == id }
    }
}

/** A theme and why it was picked (spec 5). */
data class ModeChoice(val theme: OnboardingTheme, val reason: ModeReason)

/**
 * A voice setup can name: the stored [id] is `ava`, `theo` or `mira` for the three first-release voices (so a saved setup
 * still reads) and the reader's own voice id (`kokoro:7`, `supertonic:9`) for every other. [displayName] and [details]
 * come from the one catalogue, the reader's names ([voiceLabel]).
 */
data class VoiceId(val id: String) {
    /** The reader's voice id (`kokoro:3`), the one the reader and the packs know. */
    val readerId: String get() = LEGACY_READER_IDS[id] ?: id
    val engine: VoiceEngine get() = if (readerId.startsWith("supertonic:")) VoiceEngine.Supertonic else VoiceEngine.Kokoro
    val displayName: String get() = SetupVoiceCatalog.find(readerId)?.name ?: readerId
    val details: String get() = SetupVoiceCatalog.find(readerId)?.details ?: ""

    /** What analytics may carry: no colon. */
    val analyticsId: String get() = id.replace(':', '_')

    /** The bundled clip of this voice reading the voice step's passage (under `files/`), and the timings of its sentences. */
    val sampleAudioPath: String get() = "audio/voices/${readerId.replace(':', '_')}.m4a"
    val sampleTimingsPath: String get() = "audio/voices/${readerId.replace(':', '_')}-timings.json"

    companion object {
        private val LEGACY_READER_IDS = mapOf("ava" to "kokoro:3", "theo" to "kokoro:16", "mira" to "kokoro:7")
        val Ava = VoiceId("ava")
        val Theo = VoiceId("theo")
        val Mira = VoiceId("mira")

        /** The first-release voices. */
        val entries: List<VoiceId> = listOf(Ava, Theo, Mira)

        /** A saved id or a reader id of a voice the catalogue knows; the same voice always gives the same value. */
        fun fromId(raw: String?): VoiceId? {
            val id = raw ?: return null
            if (id in LEGACY_READER_IDS) return VoiceId(id)
            LEGACY_READER_IDS.entries.firstOrNull { it.value == id }?.let { return VoiceId(it.key) }
            return if (SetupVoiceCatalog.find(id) != null) VoiceId(id) else null
        }
    }
}

/**
 * The starter book id (and the `onboarding-first-book` variant analytics still carry). Onboarding shows Frankenstein everywhere
 * (owner, 2026-11-30): a setup saved with another id (`pp`, `md`, `je`) reads as [Fr].
 */
enum class Variant(val id: String) {
    Fr("fr");

    companion object {
        const val EXPERIMENT = "onboarding-first-book"
        private val legacy = setOf("pp", "md", "je")
        fun fromId(id: String?): Variant? = if (id in legacy) Fr else entries.firstOrNull { it.id == id }
    }
}

/** The shipped epub of this choice: the one source for the skip dialog's book and the file that is added. */
fun Variant.starterFile(): String = "frankenstein.epub"

/** Spec 6: data only, no assets. Paths are the spec's placeholders. */
data class StarterBook(
    val variant: Variant,
    val title: String,
    val author: String,
    val coverIndex: Int,
    val sizeLabel: String,
    val where: String,
    val text: List<String>,
    /** The book's language tag; the voice lists are filtered to it. The shipped classics are English. */
    val language: String = "en",
    /**
     * What follows [text] in the book, for a tall card to fill (QA-BUG-2902). Shown plain after the clip's own sentences: the clip, its timings and the
     * highlight cover [text] only.
     */
    val continuation: List<String> = emptyList(),
) {
    val id: String get() = variant.id
}

object StarterBooks {
    val all: List<StarterBook> = listOf(
        StarterBook(
            Variant.Fr, "Frankenstein", "Mary Shelley", 3, "0.7 MB", "Letter 1",
            listOf(
                "You will rejoice to hear that no disaster has accompanied the commencement of an enterprise which you have regarded with such evil forebodings.",
                "I arrived here yesterday, and my first task is to assure my dear sister of my welfare and increasing confidence in the success of my undertaking.",
            ),
            continuation = listOf(
                "I am already far north of London, and as I walk in the streets of Petersburgh, I feel a cold northern breeze play upon my cheeks, which braces my nerves and fills me with delight.",
                "Do you understand this feeling?",
                "This breeze, which has travelled from the regions towards which I am advancing, gives me a foretaste of those icy climes.",
                "Inspirited by this wind of promise, my daydreams become more fervent and vivid.",
                "I try in vain to be persuaded that the pole is the seat of frost and desolation; it ever presents itself to my imagination as the region of beauty and delight.",
                "There, Margaret, the sun is for ever visible, its broad disk just skirting the horizon and diffusing a perpetual splendour.",
                "There—for with your leave, my sister, I will put some trust in preceding navigators—there snow and frost are banished; and, sailing over a calm sea, we may be wafted to a land surpassing in wonders and in beauty every region hitherto discovered on the habitable globe.",
            ),
        ),
    )

    fun of(variant: Variant): StarterBook = all.first { it.variant == variant }
}

/** The language of the book chosen in setup (the voice lists follow it). */
val OnboardingState.bookLanguage: String get() = StarterBooks.of(book ?: variant).language

sealed interface VoiceDownloadState {
    data object Idle : VoiceDownloadState
    data class Downloading(val bytes: Long) : VoiceDownloadState
    data object Done : VoiceDownloadState
    data object Failed : VoiceDownloadState
}

/** Spec 3. [book] null means "I'll add one later". */
data class OnboardingState(
    val stepId: StepId = StepId.Welcome,
    val seen: List<StepId> = emptyList(),
    val returnTo: StepId? = null,
    val theme: OnboardingTheme,
    val modeReason: ModeReason,
    val book: Variant?,
    val bookChosen: Boolean = false,
    val voice: VoiceId = VoiceId.Ava,
    val speed: Float = DEFAULT_SPEED,
    val textSize: Int = DEFAULT_TEXT_SIZE,
    val plan: String? = null,
    val skipped: Boolean = false,
    val finished: Boolean = false,
    val tipsSeen: List<StepId> = emptyList(),
    val installId: String,
    val variant: Variant,
    val voiceDownloads: Map<VoiceId, VoiceDownloadState> = emptyMap(),
    /** A skip chose a starter book that is not in the library yet (saved, so a restart still adds it). */
    val starterPending: Boolean = false,
    /** When setup ended (epoch ms), for the seven-day check of the voice; null for a setup saved before it existed. */
    val finishedAtMs: Long? = null,
    /** The seven-day event went out (once). */
    val voiceRetentionSent: Boolean = false,
    /** A book the person added themselves on the book step (already in the library); [book] is null then. */
    val ownBook: OwnBook? = null,
) {
    companion object {
        const val DEFAULT_SPEED = 1.0f
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 3.0f
        const val DEFAULT_TEXT_SIZE = 18
        const val MIN_TEXT_SIZE = 14
        const val MAX_TEXT_SIZE = 26
    }
}

/** A book added from a file on the book step: its library id, a title for the Ready step, and the file card's name and size. */
data class OwnBook(val libraryBookId: String?, val title: String, val fileName: String, val sizeBytes: Long?)

/** The speed as shown everywhere (voice step, summary, skip dialog): whole numbers without a decimal ("1"), else as is ("1.25"). */
fun speedText(speed: Float): String = if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()

/** Spec 9. Prices come from the store: null here, never hard-coded. */
data class PaywallPlan(val id: String, val name: String, val price: String? = null, val points: List<String> = emptyList())

data class PaywallConfig(
    val enabled: Boolean = false,
    val showOnSkip: Boolean = true,
    val plans: List<PaywallPlan> = emptyList(),
)

/** Spec 9: the store purchase's outcome. A rejected purchase is [Failed]; the person backing out is [Cancelled], not an error. */
enum class PurchaseResult { Success, Cancelled, Failed }

/** The paywall's purchase while the person is on `plan`. */
sealed interface PurchaseState {
    data object Idle : PurchaseState
    data class Pending(val planId: String) : PurchaseState
    data class Failed(val planId: String) : PurchaseState
}

object PaywallPurchase {
    /** A tap while one purchase is pending changes nothing. */
    fun start(state: PurchaseState, planId: String): PurchaseState =
        if (state is PurchaseState.Pending) state else PurchaseState.Pending(planId)

    fun finish(state: PurchaseState, result: PurchaseResult): PurchaseState =
        if (state !is PurchaseState.Pending) state
        else if (result == PurchaseResult.Failed) PurchaseState.Failed(state.planId) else PurchaseState.Idle

    fun mainEnabled(state: PurchaseState): Boolean = state !is PurchaseState.Pending
}

object PaywallPlans {
    const val FREE_ID = "free"

    /** The plan ids analytics may carry by name; anything else a config holds is sent as "other". Keep in step with the sanitizer's `plan` list. */
    val KNOWN_IDS = setOf(FREE_ID, "plus")

    fun isFree(planId: String): Boolean = planId == FREE_ID

    /** The free plan always leads, whatever the config holds. */
    fun withFree(plans: List<PaywallPlan>): List<PaywallPlan> {
        val free = plans.firstOrNull { isFree(it.id) } ?: PaywallPlan(FREE_ID, "Parrot")
        return listOf(free) + plans.filterNot { isFree(it.id) }
    }
}

/** No remote-config service exists yet: the flags sit behind this. */
interface OnboardingFlags {
    fun paywall(): PaywallConfig
    fun variantOverride(): Variant?
}

class InMemoryOnboardingFlags(
    var paywall: PaywallConfig = PaywallConfig(),
    var variantOverride: Variant? = null,
) : OnboardingFlags {
    override fun paywall(): PaywallConfig = paywall
    override fun variantOverride(): Variant? = variantOverride
}

/** A source Parrot can connect; setup's "Your first book" lists [forSetup], and picking one opens its connect screen over setup. */
enum class SetupSource(val id: String) {
    ParrotCloud("cloud"), Storyteller("storyteller"), Audiobookshelf("audiobookshelf"), Opds("opds"), Dropbox("dropbox"), Kosync("kosync");

    companion object {
        fun fromId(id: String?): SetupSource? = entries.firstOrNull { it.id == id }

        /** The book sources setup's sheet lists. */
        val forSetup: List<SetupSource> = listOf(Storyteller, Audiobookshelf, Opds, Dropbox)
    }
}
