package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Run 5: what the card is told about the offer. */
class DropboxBookAudioInputsTest {
    private val heart = PreparedVoiceSettings("af_heart", "v1", 1f, 1f)
    private val nova = PreparedVoiceSettings("af_nova", "v1", 1f, 1f)

    private fun chapter(href: String, size: Long, voice: PreparedVoiceSettings) = DropboxChapterAudio(
        href, "/Parrot/Prepared audio/k/$href",
        DropboxPreparedSidecar(2, "t", voice, "label", size, "s"),
    )

    private fun voice(settings: PreparedVoiceSettings, label: String?, vararg chapters: Pair<String, Long>) =
        DropboxVoiceAudio(settings, label, chapters.map { chapter(it.first, it.second, settings) })

    private fun inputs(
        offer: DropboxBookOffer?,
        installed: Set<String> = emptySet(),
        free: Long = Long.MAX_VALUE,
        online: Boolean = true,
        fetching: Pair<Int, Int>? = null,
    ) = dropboxBookAudioInputs(offer, heart, { it in installed }, free, online, fetching) { it }

    @Test fun `no answer and none and unavailable give no card inputs`() {
        assertNull(inputs(null))
        assertNull(inputs(DropboxBookOffer(DropboxPreparedOffer.None)))
        assertNull(inputs(DropboxBookOffer(DropboxPreparedOffer.Unavailable)))
    }

    @Test fun `the chosen voice carries its count its size and what is still missing`() {
        val offer = DropboxBookOffer(DropboxPreparedOffer.Found(listOf(voice(heart, "Heart", "a" to 10L, "b" to 20L, "c" to 30L)), mismatched = 0))
        val facts = assertNotNull(inputs(offer, installed = setOf("a")))
        val chosen = assertNotNull(facts.chosen)
        assertEquals(3, chosen.chapters)
        assertEquals(60L, chosen.totalBytes)
        assertEquals(50L, chosen.remainingBytes)
        assertEquals(1, chosen.installed)
        assertEquals("Heart", chosen.voiceLabel)
    }

    @Test fun `another voice is listed apart and the chosen voice stays first`() {
        val offer = DropboxBookOffer(DropboxPreparedOffer.Found(listOf(voice(nova, "Nova", "a" to 5L), voice(heart, "Heart", "a" to 7L, "b" to 7L)), mismatched = 0))
        val facts = assertNotNull(inputs(offer))
        assertEquals(2, facts.chosen?.chapters)
        assertEquals(listOf("Nova"), facts.others.map { it.voiceLabel })
    }

    @Test fun `only another voice leaves the chosen voice empty`() {
        val offer = DropboxBookOffer(DropboxPreparedOffer.Found(listOf(voice(nova, "Nova", "a" to 5L)), mismatched = 0))
        val facts = assertNotNull(inputs(offer))
        assertNull(facts.chosen)
        assertEquals(1, facts.others.size)
    }

    @Test fun `mismatched chapters and the cache flag and the network are passed on`() {
        val offer = DropboxBookOffer(DropboxPreparedOffer.Found(listOf(voice(heart, "Heart", "a" to 5L)), mismatched = 4), fromCache = true)
        val facts = assertNotNull(inputs(offer, free = 123L, online = false, fetching = 2 to 5))
        assertEquals(4, facts.mismatched)
        assertEquals(true, facts.fromCache)
        assertEquals(false, facts.online)
        assertEquals(123L, facts.freeBytes)
        assertEquals(2 to 5, facts.fetching)
    }

    @Test fun `a voice without a label is named by its voice id`() {
        val offer = DropboxBookOffer(DropboxPreparedOffer.Found(listOf(voice(heart, " ", "a" to 5L)), mismatched = 0))
        assertEquals(preparationVoiceLabel("af_heart") ?: "af_heart", assertNotNull(inputs(offer)?.chosen).voiceLabel)
    }

    @Test fun `a voice with no name at all has no label`() {
        val system = PreparedVoiceSettings(null, "v1", 1f, 1f)
        val offer = DropboxBookOffer(DropboxPreparedOffer.Found(listOf(voice(system, null, "a" to 5L)), mismatched = 0))
        val facts = assertNotNull(dropboxBookAudioInputs(offer, system, { false }, Long.MAX_VALUE, true, null) { it })
        assertNull(facts.chosen?.voiceLabel)
    }
}
