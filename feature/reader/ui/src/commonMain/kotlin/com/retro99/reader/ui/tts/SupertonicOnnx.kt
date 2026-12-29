package com.retro99.reader.ui.tts

import com.retro99.base.bookLanguageCode
import com.retro99.g2p.expandEnglishAbbreviations
import com.retro99.g2p.spellOutEnglishNumbers
import com.retro99.g2p.spellOutSlovenianNumbers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/** Flow-matching steps every platform generates with; 5 sounds as good as 8 and is about a third faster (owner blind test 2026-12-05). */
const val SUPERTONIC_GENERATION_STEPS = 5

/**
 * Supertonic 3 on four bare [OnnxSession]s, the pipeline sherpa-onnx 1.13.8 ran
 * (`offline-tts-supertonic-impl.cc`, Apache-2.0): characters -> ids through
 * unicode_indexer.bin, the duration predictor, the text encoder, [steps] flow-matching
 * steps from Gaussian noise in the vector estimator, then the vocoder.
 *
 * Not thread safe: the synthesizer runs one generation at a time.
 */
class SupertonicOnnx(
    private val durationPredictor: OnnxSession,
    private val textEncoder: OnnxSession,
    private val vectorEstimator: OnnxSession,
    private val vocoder: OnnxSession,
    ttsJson: String,
    unicodeIndexer: ByteArray,
    voiceStyle: ByteArray,
    private val random: Random = Random.Default,
) : AutoCloseable {

    val sampleRate: Int
    private val chunkSize: Int
    private val latentDim: Int

    init {
        val config = Json.parseToJsonElement(ttsJson).jsonObject
        val ae = config.getValue("ae").jsonObject
        val ttl = config.getValue("ttl").jsonObject
        sampleRate = ae.getValue("sample_rate").jsonPrimitive.int
        val compress = ttl.getValue("chunk_compress_factor").jsonPrimitive.int
        chunkSize = ae.getValue("base_chunk_size").jsonPrimitive.int * compress
        latentDim = ttl.getValue("latent_dim").jsonPrimitive.int * compress
    }

    private val indexer: IntArray = unicodeIndexer.littleEndianInts()

    // voice.bin: six int64 dims (ttl: speakers x a x b, dp: speakers x c x d), then the floats.
    val numSpeakers = voiceStyle.littleEndianLong(0).toInt()
    private val ttl: List<OnnxTensorData.Floats>
    private val dp: List<OnnxTensorData.Floats>

    init {
        val ttlShape = longArrayOf(1, voiceStyle.littleEndianLong(8), voiceStyle.littleEndianLong(16))
        val dpShape = longArrayOf(1, voiceStyle.littleEndianLong(32), voiceStyle.littleEndianLong(40))
        val ttlSlice = (ttlShape[1] * ttlShape[2]).toInt()
        val dpSlice = (dpShape[1] * dpShape[2]).toInt()
        require(numSpeakers > 0 && voiceStyle.littleEndianLong(24) == numSpeakers.toLong()) { "voice.bin: bad speaker dims" }
        require(voiceStyle.size.toLong() == 48L + (ttlSlice.toLong() + dpSlice) * numSpeakers * 4) {
            "voice.bin: size does not match its header"
        }
        ttl = speakerStyles(voiceStyle, 48, ttlSlice, ttlShape)
        dp = speakerStyles(voiceStyle, 48 + numSpeakers * ttlSlice * 4, dpSlice, dpShape)
    }

    private fun speakerStyles(bin: ByteArray, offset: Int, size: Int, shape: LongArray): List<OnnxTensorData.Floats> =
        List(numSpeakers) { speaker ->
            OnnxTensorData.Floats(bin.littleEndianFloats(offset + speaker * size * 4, size), shape, reuseInput = true)
        }

    /** Audio for [text], or null when [isCancelled] turned true between steps; a short silence when it has nothing to say. */
    fun generate(
        text: String,
        speakerId: Int,
        speed: Float,
        steps: Int,
        language: String = "en",
        isCancelled: () -> Boolean = { false },
    ): FloatArray? = pipeline(text, speakerId, language) { chunk, sid ->
        process(chunk, language, sid, speed, steps, runModel = { session, inputs -> session.run(inputs) }) { initial ->
            denoiseAndVocode(initial, steps, isCancelled) { session, inputs -> session.run(inputs) }
        }
    }

    /**
     * [generate] for a runtime whose models run asynchronously (the web's onnxruntime-web): the
     * same pieces, cancelled with the calling coroutine. [render] can keep intermediate tensors
     * in the runtime after [run] computes the duration and text embedding. Returning null from
     * [render] uses [run] for the remaining models too.
     */
    suspend fun generateAsync(
        text: String,
        speakerId: Int,
        speed: Float,
        steps: Int,
        language: String = "en",
        render: (suspend (List<OnnxTensorData.Floats>, Int) -> OnnxTensorData.Floats?)? = null,
        run: suspend (OnnxSession, List<OnnxTensorData>) -> OnnxTensorData.Floats,
    ): FloatArray = pipeline(text, speakerId, language) { chunk, sid ->
        process(chunk, language, sid, speed, steps, runModel = { session, inputs -> run(session, inputs) }) { initial ->
            render?.invoke(initial, steps) ?: denoiseAndVocode(initial, steps, { false }) { session, inputs ->
                run(session, inputs)
            }
        }
    }!!

    // One pipeline for both, inline so the suspending caller's [runPiece] may suspend. Null when a piece returns null.
    private inline fun pipeline(text: String, speakerId: Int, language: String, runPiece: (String, Int) -> FloatArray?): FloatArray? {
        if (!hasSomethingToSay(text)) return nothingToSaySilence(sampleRate)
        val sid = speakerId.coerceIn(0, numSpeakers - 1)
        val pieces = mutableListOf<FloatArray>()
        val prepared = when (language) {
            "en" -> supertonicEnglishText(text)
            "sl" -> spellOutSlovenianNumbers(text) // the model reads Slovenian digits wrongly (round-trip check, 2026-11-14)
            else -> text
        }
        for (chunk in chunkText(prepared.trim(), MAX_CHUNK_CHARS)) {
            pieces += playableRun { runPiece(chunk, sid) } ?: return null
        }
        val silence = (SILENCE_SECONDS * sampleRate).toInt()
        val out = joinPcm(pieces, silence)
        return out.takeIf { it.isNotEmpty() } ?: nothingToSaySilence(sampleRate)
    }

    private inline fun process(
        text: String,
        language: String,
        sid: Int,
        speed: Float,
        steps: Int,
        runModel: (OnnxSession, List<OnnxTensorData>) -> OnnxTensorData.Floats,
        render: (List<OnnxTensorData.Floats>) -> OnnxTensorData.Floats?,
    ): FloatArray? {
        val ids = supertonicTextIds(text, language, indexer)
        if (ids.isEmpty()) return FloatArray(0)
        val textIds = OnnxTensorData.Longs(ids, longArrayOf(1, ids.size.toLong()))
        val textMask = OnnxTensorData.Floats(
            FloatArray(ids.size) { 1f }, longArrayOf(1, 1, ids.size.toLong()), reuseInput = true,
        )
        val styleTtl = ttl[sid]
        val styleDp = dp[sid]

        var duration = runModel(durationPredictor, listOf(textIds, styleDp, textMask)).data.single()
        if (speed != 1f) duration = (duration / speed).coerceAtLeast(MIN_DURATION)
        val textEmbedding = runModel(textEncoder, listOf(textIds, styleTtl, textMask)).let { embedding ->
            OnnxTensorData.Floats(embedding.data, embedding.shape, reuseInput = true)
        }

        val wavLength = (duration * sampleRate).toLong().coerceAtLeast(1)
        val latentLength = ceil(wavLength.toDouble() / chunkSize).toInt().coerceAtMost(MAX_LATENT_LEN)
        val latentShape = longArrayOf(1, latentDim.toLong(), latentLength.toLong())
        // With one sentence per batch the latent mask is all ones, so the noise needs no masking.
        val latentMask = OnnxTensorData.Floats(
            FloatArray(latentLength) { 1f }, longArrayOf(1, 1, latentLength.toLong()), reuseInput = true,
        )
        val initial = listOf(
            OnnxTensorData.Floats(gaussianNoise(latentDim * latentLength), latentShape),
            textEmbedding,
            styleTtl,
            latentMask,
            textMask,
            OnnxTensorData.Floats(floatArrayOf(0f), longArrayOf(1)),
            OnnxTensorData.Floats(floatArrayOf(steps.toFloat()), longArrayOf(1), reuseInput = true),
        )
        val wav = render(initial) ?: return null
        // The vocoder pads to whole latent chunks; keep only the predicted duration.
        val batched = wav.shape.size == 3 || (wav.shape.size == 2 && wav.shape[0] == 1L)
        return if (batched) wav.data.copyOf(minOf(wavLength, wav.data.size.toLong()).toInt()) else wav.data
    }

    private inline fun denoiseAndVocode(
        initial: List<OnnxTensorData.Floats>,
        steps: Int,
        isCancelled: () -> Boolean,
        runModel: (OnnxSession, List<OnnxTensorData>) -> OnnxTensorData.Floats,
    ): OnnxTensorData.Floats? {
        val latentShape = initial[0].shape
        var latent = initial[0].data
        for (step in 0 until steps) {
            if (isCancelled()) return null
            val inputs = if (step == 0) initial else initial.toMutableList().apply {
                this[0] = OnnxTensorData.Floats(latent, latentShape)
                this[5] = OnnxTensorData.Floats(floatArrayOf(step.toFloat()), initial[5].shape)
            }
            latent = runModel(vectorEstimator, inputs).data
        }
        if (isCancelled()) return null
        return runModel(vocoder, listOf(OnnxTensorData.Floats(latent, latentShape)))
    }

    private fun gaussianNoise(size: Int): FloatArray = FloatArray(size) {
        // Box-Muller; sherpa-onnx drew from std::normal_distribution(0, 1).
        val u1 = random.nextDouble().coerceAtLeast(Double.MIN_VALUE)
        (sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * random.nextDouble())).toFloat()
    }

    fun terminate() {
        durationPredictor.terminate()
        textEncoder.terminate()
        vectorEstimator.terminate()
        vocoder.terminate()
    }

    override fun close() {
        durationPredictor.close()
        textEncoder.close()
        vectorEstimator.close()
        vocoder.close()
    }

    private companion object {
        const val MIN_DURATION = 0.1f
        const val MAX_LATENT_LEN = 10_000
        const val MAX_CHUNK_CHARS = 300
        const val SILENCE_SECONDS = 0.3f
    }
}

/**
 * The codes Supertonic 3 speaks: the "Language Support" table of the pack's own README.md
 * (tts.json and unicode_indexer.bin list none). RA-62.
 */
private val SUPERTONIC_LANGUAGES = setOf(
    "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu",
    "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
)

/**
 * The one switch for the Slovenian natural voice. Off for 1.0: the owner listened to it on 2026-11-14 and the
 * quality is not acceptable (QA-BUG-0510). Everything Slovenian (the number speller, the model's
 * "sl" tag) stays; turn this on, with a better voice, to offer it again.
 */
internal const val SLOVENIAN_NATURAL_VOICE = false

private fun supertonicLanguages(slovenian: Boolean): Set<String> =
    if (slovenian) SUPERTONIC_LANGUAGES else SUPERTONIC_LANGUAGES - "sl"

/** Whether Supertonic speaks the book's [language] (English included); false for none or an unsupported one. */
internal fun isSupertonicLanguage(language: String?, slovenian: Boolean = SLOVENIAN_NATURAL_VOICE): Boolean =
    bookLanguageCode(language) in supertonicLanguages(slovenian)

/** The Supertonic code for a book's BCP 47 [language], by its primary subtag; "en" when unknown or unsupported. */
internal fun supertonicLanguage(language: String?, slovenian: Boolean = SLOVENIAN_NATURAL_VOICE): String =
    bookLanguageCode(language)?.takeIf { code -> code in supertonicLanguages(slovenian) } ?: "en"

/**
 * The language a cache or prepared key carries (RA-62): the code for a non-English Supertonic
 * book, else null, so every other key is the one made before.
 */
internal fun supertonicKeyLanguage(voiceId: String?, language: String?, slovenian: Boolean = SLOVENIAN_NATURAL_VOICE): String? =
    if (voiceId.isSupertonicVoice()) supertonicLanguage(language, slovenian).takeIf { code -> code != "en" } else null

/**
 * The voice a book is read in: [voiceId], except a Supertonic voice on a Slovenian book while the Slovenian natural voice
 * is off, which gives way to the device's Slovenian voice, else null (the device's own default voice). The saved choice is
 * not touched, so English books keep their voice. The same for a saved own voice on a phone that cannot run it.
 */
internal fun voiceForBook(
    voiceId: String?,
    bookLanguage: String?,
    voices: () -> List<TtsVoice>,
    defaultVoiceId: () -> String?,
    slovenian: Boolean = SLOVENIAN_NATURAL_VOICE,
    artur: Boolean = SLOVENIAN_ARTUR_VOICE,
): String? {
    val code = bookLanguageCode(bookLanguage)
    if (artur && code == "sl" && voices().any { it.id == ARTUR_VOICE_ID && it.isDownloaded }) return ARTUR_VOICE_ID
    // artur reads Slovenian only, and only where its pack is installed and the platform has the engine: a saved artur
    // anywhere else (another language, pack deleted or never installed, a voice id synced from an iPhone or another phone,
    // the flag off) gives way to the device's voice for the book.
    if (voiceId.isPiperVoice()) return resolveSentenceVoice(code ?: "en", null, voices(), defaultVoiceId())?.id
    // The own voice is in the list only where this phone can run it (ownVoiceVoices: the flag, the memory gate, a load that
    // crashed, the model, the recording). A saved "ownvoice:me" anywhere else (it syncs with the settings) gives way to the
    // device's voice for the book; asked again on every read, so the voice is back as soon as the phone can run it.
    if (voiceId.isOwnVoice() && voices().none { it.id == voiceId && it.isDownloaded }) {
        return resolveSentenceVoice(code ?: "en", null, voices(), defaultVoiceId())?.id
    }
    if (slovenian || !voiceId.isSupertonicVoice() || bookLanguageCode(bookLanguage) != "sl") return voiceId
    return resolveSentenceVoice("sl", null, voices(), defaultVoiceId())?.id
}

/**
 * sherpa-onnx's Supertonic text clean-up (`SupertonicUnicodeProcessor`) then the character
 * ids: NFKD letters looked up in unicode_indexer.bin, past its end as 0. A character the
 * table marks unknown (-1) is dropped: the model has no such id.
 */
internal fun supertonicTextIds(text: String, language: String, indexer: IntArray): LongArray {
    val prepared = "<$language>${preprocessSupertonicText(text)}</$language>"
    // sherpa's table holds only 16-bit code points; anything above is dropped, as it was.
    val bmp = buildString { prepared.forEach { if (!it.isSurrogate()) append(it) } }
    // shortcut: NFKD of the whole string, not per character as sherpa did; they differ only
    // in the order of stacked combining marks, which English text does not have.
    val decomposed = nfkd(bmp)
    val ids = LongArray(decomposed.length)
    var n = 0
    for (c in decomposed) {
        val id = if (c.code < indexer.size) indexer[c.code] else 0
        if (id >= 0) ids[n++] = id.toLong()
    }
    return ids.copyOf(n)
}

private val SUPERTONIC_REPLACEMENTS = listOf(
    "–" to "-", "‑" to "-", "—" to "-", "_" to " ", "“" to "\"", "”" to "\"",
    "‘" to "'", "’" to "'", "´" to "'", "`" to "'", "[" to " ", "]" to " ",
    "|" to " ", "/" to " ", "#" to " ", "→" to " ", "←" to " ", "♥" to "", "☆" to "",
    "♡" to "", "©" to "", "\\" to "", "@" to " at ", "e.g.," to "for example, ", "i.e.," to "that is, ",
)
private const val SUPERTONIC_ENDINGS = ".!?;:,'\")]}>"
private const val SUPERTONIC_ENDING_CODEPOINTS = "…。」』】〉》›»“”‘’"

internal fun preprocessSupertonicText(text: String): String {
    var result = text
    for ((from, to) in SUPERTONIC_REPLACEMENTS) result = result.replace(from, to)
    result = buildString {
        var i = 0
        while (i < result.length) {
            // Emoji: code points U+1F000..U+1FFFF (UTF-8 F0 9F ..), surrogate pair D83C..D83F.
            if (result[i].code in 0xD83C..0xD83F && i + 1 < result.length && result[i + 1].isLowSurrogate()) {
                i += 2
                continue
            }
            if (result[i] == ' ' && i + 1 < result.length && result[i + 1] in ",.!?;:'") {
                append(result[i + 1])
                i += 2
                continue
            }
            append(result[i])
            i++
        }
    }
    result = result.replace("\"\"", "\"").replace("''", "'")
    result = result.replace(Regex("[ \t\n\u000B\u000C\r]+"), " ").trim(' ')
    if (result.isNotEmpty() && result.last() !in SUPERTONIC_ENDINGS && result.last() !in SUPERTONIC_ENDING_CODEPOINTS) {
        result += "."
    }
    return result
}

// Invisible characters go; marks Supertonic's vocabulary lacks become ones it has (long dashes
// become "—", which the dash rules below turn into a pause).
private val SUPERTONIC_ENGLISH_MARKS = listOf(
    "\u00AD" to "", "\u200B" to "", "\u200C" to "", "\u200D" to "", "\u2060" to "", "\uFEFF" to "",
    "⸺" to "—", "―" to "—", "‒" to "-", "\u2010" to "-", "\u2011" to "-",
    "„" to "\"", "‚" to "'", "‹" to "'", "›" to "'", "′" to "'", "″" to "\"",
)
private val SPACED_DASH = Regex("(?<=\\s)[-–](?=\\s)")
// Between a letter and a digit (B–52) an en dash is a hyphen; between letters (Paris–London) a long dash.
private val LETTER_EN_DASH = Regex("(?<=\\p{L})–(?=\\d)|(?<=\\d)–(?=\\p{L})")
// Only an opening quote or bracket (at the start or after a space) drops the dash after it: "Stop!"—he.
private val LEADING_DASH = Regex("(^|(?<!\\S)[\"“(])\\s*—+\\s*")
private val HYPHEN_RUN = Regex("-{2,}")
// A dash before a full stop ("I was—. Then"), a closing quote, ! or ? or the end breaks off.
// A straight quote counts as closing only before a space, punctuation or the end, so "shouted—\"Run!\"" pauses.
private val TRAILING_DASH = Regex("\\s*—+\\s*(?:\\.+|(?=\\s*(?:[”’»)!?]|[\"'](?=\\s|$|[.,;:!?])|$)))")
private val INNER_DASH = Regex("\\s*,?\\s*—+\\s*,?\\s*")

/**
 * English text as Supertonic should hear it, run once on the whole sentence before
 * [chunkText]: invisible and unknown marks cleaned, abbreviations as words ([expandEnglishAbbreviations]),
 * numbers, times, fractions and ranges spelled ([spellOutEnglishNumbers], accents kept), and
 * a long dash as ", " (or "..." where the sentence or quote breaks off), because the model
 * has no dash and hears "-" as a compound. Real hyphens stay.
 */
internal fun supertonicEnglishText(text: String): String {
    var t = text
    for ((from, to) in SUPERTONIC_ENGLISH_MARKS) t = t.replace(from, to)
    t = HYPHEN_RUN.replace(t, "—") // "--", "---": one long dash
    t = t.filterNot { it.code in 0x2600..0x27BF } // symbols and dingbats (☀ ✂), as the emoji filter
    t = expandEnglishAbbreviations(t) // Kokoro's list, as text
    t = LETTER_EN_DASH.replace(t, "-") // before numbers are spelled, so "B–52" is still letter and digit
    t = spellOutEnglishNumbers(t)
    t = SPACED_DASH.replace(t, "—")
    t = t.replace("–", "—")
    t = LEADING_DASH.replace(t) { it.groupValues[1] }
    t = TRAILING_DASH.replace(t, "...")
    return INNER_DASH.replace(t, ", ")
}

/** sherpa-onnx's `ChunkText`, reduced: Parrot hands over one sentence, so this only splits long ones. */
internal fun chunkText(text: String, maxChars: Int): List<String> {
    if (text.isEmpty()) return emptyList()
    val chunks = mutableListOf<String>()
    var rest = text
    while (rest.length > maxChars) {
        val cut = rest.lastIndexOf(' ', maxChars).takeIf { it > 0 } ?: maxChars
        chunks += rest.substring(0, cut).trim()
        rest = rest.substring(cut).trim()
    }
    if (rest.isNotEmpty()) chunks += rest
    return chunks
}

/** Unicode compatibility decomposition (NFKD). */
internal expect fun nfkd(text: String): String
