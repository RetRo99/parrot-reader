package com.retro99.reader.ui.tts

import com.retro99.g2p.KokoroG2p
import com.retro99.g2p.KokoroTokens
import okio.Path.Companion.toOkioPath
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.random.Random
import kotlin.test.Test

/**
 * Not a check: renders the punctuation report's regression sentences for listening
 * (docs/manual-qa-evidence/2026-10-20/tts-punctuation). Runs only with PARROT_AB_RENDER set
 * to an output folder and the packs NeuralPackSynthesisTest uses; PARROT_AB_VARIANT names
 * the code being rendered ("old" on main, "new" on the branch). Kokoro af_heart at silence
 * scale 0.2 (the app's), 0.5 and 1.0; Supertonic speaker 0 with a fixed noise seed.
 */
class PunctuationAbRenderTest {

    private val out = System.getenv("PARROT_AB_RENDER")?.let(::File)
    private val variant = System.getenv("PARROT_AB_VARIANT") ?: "new"
    private val home = File(System.getProperty("user.home"))
    private val kokoroDir = File(home, ".cache/parrot-tts-pack/kokoro")
    private val supertonicDir = File(home, ".cache/parrot-tts-pack/supertonic")
    private val g2pDir = File(home, ".cache/parrot-g2p/v1")

    @Test
    fun `render Kokoro at three silence scales`() {
        assumeTrue(out != null && File(kokoroDir, "model.int8.onnx").isFile && File(g2pDir, "g2p_en.bin").isFile)
        out!!.mkdirs()
        KokoroOnnx(
            session = openOnnxSession(File(kokoroDir, "model.int8.onnx").path, numThreads = 4),
            voicesBin = File(kokoroDir, "voices.bin").readBytes(),
            tokens = KokoroTokens(File(kokoroDir, "tokens.txt").readText()),
            loadG2p = { british -> KokoroG2p.load(g2pDir.toOkioPath(), british) },
        ).use { kokoro ->
            for ((n, text) in SENTENCES) {
                // generate() is run() then scaleSilence(0.2); the other scales need the raw audio.
                val raw = kokoro.run(kokoro.tokenIds(text, british = false), KOKORO_DEFAULT_SPEAKER_ID, 1f)
                val scales = if (variant == "old") listOf(0.2f) else listOf(0.2f, 0.5f, 1.0f)
                for (scale in scales) {
                    val file = File(out, "kokoro-heart_%02d_%s-g2p_scale%.1f.wav".format(n, variant, scale))
                    writePcm16Wav(file.toOkioPath(), scaleSilence(raw, kokoro.sampleRate, scale), kokoro.sampleRate)
                }
            }
        }
    }

    @Test
    fun `render Supertonic with this code's text cleanup`() {
        assumeTrue(out != null && File(supertonicDir, "vocoder.int8.onnx").isFile)
        out!!.mkdirs()
        val noise = object : Random() {
            var seeded = Random(SEED)
            override fun nextBits(bitCount: Int) = seeded.nextBits(bitCount)
        }
        fun session(name: String) = openOnnxSession(File(supertonicDir, name).path, numThreads = 4)
        SupertonicOnnx(
            durationPredictor = session("duration_predictor.int8.onnx"),
            textEncoder = session("text_encoder.int8.onnx"),
            vectorEstimator = session("vector_estimator.int8.onnx"),
            vocoder = session("vocoder.int8.onnx"),
            ttsJson = File(supertonicDir, "tts.json").readText(),
            unicodeIndexer = File(supertonicDir, "unicode_indexer.bin").readBytes(),
            voiceStyle = File(supertonicDir, "voice.bin").readBytes(),
            random = noise,
        ).use { supertonic ->
            for ((n, text) in SENTENCES) {
                noise.seeded = Random(SEED)
                val audio = supertonic.generate(text, speakerId = 0, speed = 1f, steps = 8) ?: continue
                val file = File(out, "supertonic-0_%02d_%s-cleanup.wav".format(n, variant))
                writePcm16Wav(file.toOkioPath(), audio, supertonic.sampleRate)
            }
        }
    }

    private companion object {
        const val SEED = 20261020
        val SENTENCES = listOf(
            1 to "She bought apples, pears, and, after some thought, a melon.",
            2 to "I was going to tell you—but you already know.",
            3 to "The house—old, grey, half-ruined—stood alone on the hill.",
            4 to "He waited -- nothing happened.",
            5 to "A well-known, twenty-five-year-old actor.",
            6 to "The war lasted from 1914–1918.",
            7 to "See pages 12–15.",
            8 to "Well... I suppose so.",
            9 to "And then … nothing.",
            10 to "The letter (which arrived late) changed everything.",
            11 to "\"Come here,\" she said, \"and sit down.\"",
            12 to "\"Are you coming?\" he asked.",
            13 to "\"He told me, 'Never again,'\" she whispered.",
            14 to "Mr. and Mrs. Smith met Dr. Jones on St. James Street.",
            15 to "J. R. R. Tolkien wrote it.",
            16 to "We met at 3:05 p.m. and left at 10:00.",
            17 to "It cost $4.50, about 20% more than last year.",
            18 to "In the 1920s, and again in 1066 and 2001.",
            19 to "Chapter IV. Henry VIII ruled England. I said no.",
            20 to "On the 21st floor, 5 km away, it was 30°C.",
            21 to "They sold fruit, nuts, etc. Then they left.",
            22 to "He had one rule: never lie; everything else could wait.",
            23 to "No. Never. Not once.",
            24 to "You did what?!",
            26 to "The 2-year-old B-52 pilot had COVID-19.",
            27 to "Temperatures fell to -5 overnight.",
            28 to "Read and/or skim it.",
            29 to "It was a soft\u00ADhyphen\u00ADated word.",
            30 to "The road wound on past the mill, the church, the low stone bridge and the row of " +
                "cottages where the weavers had once lived, and the travellers, tired and cold and " +
                "very far from home, kept walking through the evening until the lights of the town " +
                "came into view at last—and then they stopped, because nobody could remember the way.",
        )
    }
}
