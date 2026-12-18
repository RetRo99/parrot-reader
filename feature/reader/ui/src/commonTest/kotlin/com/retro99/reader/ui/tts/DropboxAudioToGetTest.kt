package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Run 5, place D: the book page offers the audio only while some chapter of an offered voice is not on this device. */
class DropboxAudioToGetTest {
    private val heart = PreparedVoiceSettings("af_heart", "v1", 1f, 1f)
    private val nova = PreparedVoiceSettings("af_nova", "v1", 1f, 1f)

    private fun voice(settings: PreparedVoiceSettings, vararg hrefs: String) = DropboxVoiceAudio(
        settings, "label",
        hrefs.map { DropboxChapterAudio(it, "/p/$it", DropboxPreparedSidecar(2, "t", settings, "label", 1L, "s")) },
    )

    private fun found(vararg voices: DropboxVoiceAudio) = DropboxBookOffer(DropboxPreparedOffer.Found(voices.toList(), mismatched = 0))

    private fun get(
        offer: DropboxBookOffer?,
        serverId: String? = "srv",
        chosen: PreparedVoiceSettings? = null,
        held: Set<PreparedChapterId> = emptySet(),
        onDevice: (PreparedChapterId, PreparedVoiceSettings) -> Boolean = { _, _ -> false },
    ) = dropboxAudioToGet(offer, "book", serverId, chosen, { it in held }, onDevice)

    @Test fun `no offer none and unavailable have nothing to get`() {
        assertNull(get(null))
        assertNull(get(DropboxBookOffer(DropboxPreparedOffer.None)))
        assertNull(get(DropboxBookOffer(DropboxPreparedOffer.Unavailable)))
    }

    @Test fun `a voice with a chapter missing here is the one to get`() {
        val offer = found(voice(heart, "a", "b"))
        assertEquals(heart, get(offer, onDevice = { id, _ -> id.chapterHref == "a" })?.voice?.settings)
    }

    @Test fun `a voice fully on this device is skipped for the next one`() {
        val offer = found(voice(heart, "a"), voice(nova, "a"))
        assertEquals(nova, get(offer, onDevice = { _, s -> s == heart })?.voice?.settings)
    }

    @Test fun `everything already here leaves nothing to get`() {
        assertNull(get(found(voice(heart, "a", "b")), onDevice = { _, _ -> true }))
    }

    @Test fun `the chosen voice is preferred when Dropbox has it with a chapter missing`() {
        val offer = found(voice(heart, "a"), voice(nova, "a"))
        val pick = get(offer, chosen = nova)!!
        assertEquals(nova, pick.voice.settings)
        assertTrue(pick.chosen)
    }

    @Test fun `without the chosen voice the first one is taken and says it is another voice`() {
        val offer = found(voice(heart, "a"))
        val pick = get(offer, chosen = nova)!!
        assertEquals(heart, pick.voice.settings)
        assertFalse(pick.chosen)
    }

    @Test fun `the chosen voice fully on this device falls back to another voice with a gap`() {
        val offer = found(voice(heart, "a"), voice(nova, "a"))
        val pick = get(offer, chosen = nova, onDevice = { _, s -> s == nova })!!
        assertEquals(heart, pick.voice.settings)
        assertFalse(pick.chosen)
    }

    @Test fun `chapters are looked up under the books own server id`() {
        val seen = mutableSetOf<PreparedChapterId>()
        get(found(voice(heart, "a", "b")), serverId = "srv", onDevice = { id, _ -> seen += id; true })
        assertEquals(setOf(PreparedChapterId("book", "srv", "a"), PreparedChapterId("book", "srv", "b")), seen)
    }

    @Test fun `a book from a server whose chapters are on the device has nothing missing`() {
        val offer = found(voice(heart, "a", "b"))
        val here = setOf(PreparedChapterId("book", "srv", "a"), PreparedChapterId("book", "srv", "b"))
        assertNull(get(offer, serverId = "srv", onDevice = { id, _ -> id in here }))
    }

    @Test fun `chapters deleted on this device do not count as missing`() {
        val offer = found(voice(heart, "a", "b"))
        val held = setOf(PreparedChapterId("book", "srv", "a"), PreparedChapterId("book", "srv", "b"))
        assertNull(get(offer, held = held))
        assertEquals(heart, get(offer, held = setOf(PreparedChapterId("book", "srv", "a")))?.voice?.settings)
    }

    @Test fun `a persisted chosen voice that Dropbox has with a gap is offered as chosen`() {
        val offer = found(voice(heart, "a"), voice(nova, "a"))
        val pick = get(offer, chosen = PreparedVoiceSettings("af_nova", null, 1f, 1f))!!
        assertEquals(nova, pick.voice.settings)
        assertTrue(pick.chosen)
    }

    @Test fun `the same voice id with another rate is not the chosen voice`() {
        val offer = found(voice(nova, "a"))
        val pick = get(offer, chosen = PreparedVoiceSettings("af_nova", null, 1.5f, 1f))!!
        assertFalse(pick.chosen)
    }

    @Test fun `an unlabeled other voice is still named`() {
        val kokoro = KOKORO_VOICES.first().id
        assertEquals(preparationVoiceLabel(kokoro), dropboxOtherVoiceName(DropboxVoiceAudio(PreparedVoiceSettings(kokoro, "v1", 1f, 1f), null, emptyList())))
        assertTrue(preparationVoiceLabel(kokoro)!!.startsWith("Kokoro"))
        assertEquals("af_x", dropboxOtherVoiceName(DropboxVoiceAudio(PreparedVoiceSettings("af_x", "v1", 1f, 1f), null, emptyList())))
        assertEquals("Mine", dropboxOtherVoiceName(DropboxVoiceAudio(heart, "Mine", emptyList())))
    }
}
