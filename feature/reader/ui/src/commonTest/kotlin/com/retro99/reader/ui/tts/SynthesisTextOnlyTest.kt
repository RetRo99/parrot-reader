package com.retro99.reader.ui.tts

import com.retro99.g2p.spellOutEnglishNumbers
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * The punctuation clean-up changes only the text handed to a voice. The sentence text the app
 * keeps (read-aloud lights a split sentence by matching it against the page) and the
 * prepared-audio keys (hashes of that text) stay what they were on f63486a43, or every
 * prepared chapter would stop matching.
 */
class SynthesisTextOnlyTest {
    private val directory = createTestDirectory("synthesis-text-only")
    private val store = TtsAudioCacheStore(directory = directory, now = { 0L })

    @AfterTest
    fun tearDown() = directory.deleteTestTree()

    @Test
    fun `chunk text and prepared keys are the original text`() {
        val chunks = TtsSentenceChunker.chunk(PARAGRAPH)

        assertEquals(CHUNKS, chunks)
        assertEquals(KEYS, chunks.map { store.key("supertonic:0", "3", 1f, 1f, it) })
        // The voices do get different text for each of them.
        chunks.forEach { assertNotEquals(it, supertonicEnglishText(it)) }
        assertNotEquals(CHUNKS[1], spellOutEnglishNumbers(CHUNKS[1]))
    }

    @Test
    fun `the model hears the cleaned text while the chunk and its key stay the original`() {
        val engine = FakeSupertonic()
        val chunks = TtsSentenceChunker.chunk(PARAGRAPH)
        for (chunk in chunks) engine.tts.generate(chunk, 0, 1f, steps = 1)

        assertEquals(MODEL_TEXTS, engine.texts())
        assertEquals(CHUNKS, chunks)
        assertEquals(KEYS, chunks.map { store.key("supertonic:0", "3", 1f, 1f, it) })
    }

    private companion object {
        val SENTENCES = listOf(
            "The house—old, grey, half-ruined—stood alone on the hill.",
            "The war lasted from 1914–1918.",
            "We met at 3:05 p.m. and left at 10:00.",
            "They sold fruit, nuts, etc. Then they left.",
            "It was a soft\u00ADhyphen\u00ADated word.",
        )
        val PARAGRAPH = SENTENCES.joinToString(" ")

        // One sentence, as the reader splits it (dup-r4-speech: the chunker split after "p.m." before).
        val CHUNKS = listOf(
            "The house—old, grey, half-ruined—stood alone on the hill.",
            "The war lasted from 1914–1918.",
            "We met at 3:05 p.m. and left at 10:00.",
            "They sold fruit, nuts, etc. Then they left.",
            "It was a soft\u00ADhyphen\u00ADated word.",
        )

        // What the model's character ids spell for each chunk, through SupertonicOnnx.generate.
        val MODEL_TEXTS = listOf(
            "<en>The house, old, grey, half-ruined, stood alone on the hill.</en>",
            "<en>The war lasted from nineteen fourteen to nineteen eighteen.</en>",
            "<en>We met at three oh five p.m. and left at ten o'clock.</en>",
            "<en>They sold fruit, nuts, et cetera. Then they left.</en>",
            "<en>It was a softhyphenated word.</en>",
        )

        // Recorded on f63486a43; the third is the joined p.m. sentence's (dup-r4-speech), the others unchanged.
        val KEYS = listOf(
            "3c6f9d37296a8523a29b5f727d0f3a7ad5f19a20f7fb93b68990cd4e851c7a41",
            "129d3a31228491650ca54979af7cdc3f10d8c7f20bf678d3311a2296d4b15d64",
            "c5fb72cadd57b2d161d642be08ea47a73bb5816f9d313623f2dd0024ca5fb6cc",
            "a68c930be0d4ed487250cc69bfea12603ca3d933ce136f415e79749f11ae5950",
            "e830534e544c5193f4e64fcde0ffedb32de7ff4d312190ae6d9da52779832c81",
        )
    }
}
