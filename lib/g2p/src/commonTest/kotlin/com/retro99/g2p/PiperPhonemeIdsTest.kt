package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertContentEquals

class PiperPhonemeIdsTest {
    private val json = """
        {"audio": {"sample_rate": 22050}, "phoneme_id_map": {
          "_": [0], "^": [1], "${'$'}": [2], " ": [3],
          "a": [
            14
          ], "ʃ": [96], "\"": [150]
        }, "num_symbols": 256}
    """.trimIndent()

    @Test
    fun `ids pad every symbol and wrap the sentence`() {
        val ids = PiperPhonemeIds.fromVoiceJson(json)
        assertContentEquals(intArrayOf(1, 0, 14, 0, 96, 0, 3, 0, 14, 0, 2), ids.ids("aʃ a"))
    }

    @Test
    fun `a symbol the map lacks is dropped`() {
        assertContentEquals(intArrayOf(1, 0, 14, 0, 2), PiperPhonemeIds.fromVoiceJson(json).ids("a§"))
    }
}
