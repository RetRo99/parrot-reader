package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.retro99.base.ownvoice.OwnVoiceAvailability

class OwnVoiceDeleteTest {
    private val root = Files.createTempDirectory("ownvoice-delete").toFile()
    private val source = File(root.parentFile, root.name + "-source.wav").apply { writeBytes(ByteArray(2_000) { 1 }) }
    private val store = TtsPreparedStore(root, { 1_000_000L })
    private val cache = TtsAudioCacheStore(root.toOkioPath())
    private val mine = PreparedVoiceSettings(OWN_VOICE_ID, "1", 1f, 1f)
    private val other = PreparedVoiceSettings("kokoro:af_heart", "1", 1f, 1f)

    @AfterTest fun cleanup() { root.deleteRecursively(); source.delete() }

    private fun prepare(book: String, href: String, settings: PreparedVoiceSettings) {
        val id = PreparedChapterId(book, "server", href)
        val key = cache.key(settings.voiceId.orEmpty(), null, settings.rate, settings.pitch, "Sentence of $href.")
        store.begin(id, settings, listOf(key))
        store.add(id, key, source, 500)
        store.markComplete(id)
    }

    private fun ready(book: String, href: String, settings: PreparedVoiceSettings) = href in store.readyChapterHrefs(book, "server", listOf(href), settings)

    @Test
    fun `deleting the voice removes its chapters in every book`() {
        prepare("a", "c1.xhtml", mine)
        prepare("b", "c9.xhtml", mine)
        store.deleteVoice(OWN_VOICE_ID)
        assertTrue(!ready("a", "c1.xhtml", mine) && !ready("b", "c9.xhtml", mine))
    }

    @Test
    fun `chapters of other voices stay`() {
        prepare("a", "c1.xhtml", mine)
        prepare("a", "c2.xhtml", other)
        store.deleteVoice(OWN_VOICE_ID)
        assertTrue(ready("a", "c2.xhtml", other))
    }

    @Test
    fun `deleting the voice with nothing prepared is harmless`() = store.deleteVoice(OWN_VOICE_ID)

    @Test
    fun `the own voice speaks at the normal rate and the player does the speed`() {
        assertEquals(1f, TtsSpeechRate.synthesisRate(OWN_VOICE_ID, 1.5f))
        assertEquals(1.5f, TtsSpeechRate.playerSpeed(OWN_VOICE_ID, 1.5f))
        assertEquals(1.5f, TtsSpeechRate.synthesisRate("kokoro:af_heart", 1.5f))
    }

    @Test
    fun `the voice list shows the voice only when everything is there`() {
        val ready = ownVoiceVoices(OwnVoiceAvailability.Available, modelInstalled = true, hasSample = true)
        assertEquals(listOf(OWN_VOICE_ID), ready.map { it.id })
        assertTrue(ready.single().isDownloaded)
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.Hidden, true, true))
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.TooLittleMemory, true, true))
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.Unsupported, true, true))
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.Available, modelInstalled = false, hasSample = true))
        assertEquals(emptyList(), ownVoiceVoices(OwnVoiceAvailability.Available, modelInstalled = true, hasSample = false))
    }

    @Test
    fun `a chapter still being prepared in the voice is removed with its partial audio`() {
        val id = PreparedChapterId("a", "server", "c3.xhtml")
        val key = cache.key(OWN_VOICE_ID, null, 1f, 1f, "Sentence of c3.xhtml.")
        store.begin(id, mine, listOf(key))
        store.add(id, key, source, 500) // one sentence written, the chapter not complete
        fun audioFiles() = root.walkTopDown().filter { it.isFile && it.name.endsWith(".$PREPARED_AUDIO_EXTENSION") }.toList()
        assertTrue(audioFiles().isNotEmpty(), "the partial sentence is on disk")
        store.deleteVoice(OWN_VOICE_ID)
        assertEquals(emptyList(), audioFiles(), "no partial audio is left")
    }

    @Test
    fun `the decoded recording is dropped when the voice is deleted`() {
        val cache = OwnVoiceReferenceCache()
        val reference = OwnVoiceReference(FloatArray(10), 16_000, "sha-1")
        assertTrue(cache.get("sha-1") { reference } === reference)
        assertTrue(cache.holdsReference)
        cache.clear()
        assertTrue(!cache.holdsReference, "nothing of the recording is kept in memory")
    }

    @Test
    fun `a changed recording is decoded again`() {
        val cache = OwnVoiceReferenceCache()
        val first = OwnVoiceReference(FloatArray(10), 16_000, "sha-1")
        val second = OwnVoiceReference(FloatArray(12), 16_000, "sha-2")
        cache.get("sha-1") { first }
        assertTrue(cache.get("sha-2") { second } === second)
        var loads = 0
        assertTrue(cache.get("sha-2") { loads++; null } === second)
        assertEquals(0, loads, "the same hash is not decoded twice")
    }
}

