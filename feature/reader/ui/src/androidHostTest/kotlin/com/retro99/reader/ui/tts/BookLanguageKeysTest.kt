package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.coroutines.test.runTest

/**
 * RA-62: only a non-English Supertonic book's keys change. The golden keys were recorded on
 * 46c91e193, before this run, with the then `preparedKey(text, voiceId, rate, pitch)`.
 */
class BookLanguageKeysTest {

    private val root = Files.createTempDirectory("book-language-keys").toFile()
    private val cache = TtsAudioCacheStore(File(root, "cache").apply { mkdirs() }.toOkioPath())
    private val generator = TtsAudioGeneratorCore(FakeTtsSynthesizer(), cache, TtsPreparedStore(File(root, "store").apply { mkdirs() }))
    private val audio = File(root, "sentence.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun `an English or language-less Supertonic sentence keeps its key from before`() {
        for (language in listOf("en", "en-GB", null, "", "zh")) {
            assertEquals(ST_EN, generator.preparedKey(ENGLISH, SUPERTONIC, 1f, 1f, language), "language $language")
            assertEquals(ST_EN_CAPPED, generator.preparedKey(ENGLISH, SUPERTONIC, 2f, 1f, language), "language $language")
        }
    }

    @Test
    fun `Kokoro and system voices keep their keys in a French book`() {
        assertEquals(KOKORO_FR, generator.preparedKey(FRENCH, "kokoro:ff_siwis", 1f, 1f, "fr"))
        assertEquals(SYSTEM_FR, generator.preparedKey(FRENCH, "system:fr-FR", 1f, 1f, "fr"))
    }

    @Test
    fun `a French Supertonic sentence gets a key of its own`() {
        val french = generator.preparedKey(FRENCH, SUPERTONIC, 1f, 1f, "fr-FR")

        assertNotEquals(ST_FR_TEXT_NO_LANGUAGE, french)
        assertEquals(ST_FR, generator.preparedKey(FRENCH, SUPERTONIC, 1f, 1f, "fr"))
        assertEquals(french, generator.preparedKey(FRENCH, SUPERTONIC, 1f, 1f, "fr"))
        assertEquals(french, generator.preparedKeyFor(FRENCH, PreparedVoiceSettings(SUPERTONIC, null, 1f, 1f), "FR-ca"))
    }

    @Test
    fun `a French sentence and an English sentence ending in its tag never share a key`() {
        assertNotEquals(cache.key(SUPERTONIC, null, 1f, 1f, "foo", "fr"), cache.key(SUPERTONIC, null, 1f, 1f, "foo|fr", null))
    }

    @Test
    fun `an English Supertonic chapter prepared before the cap still plays from its audio`() = runTest {
        val id = PreparedChapterId("book", "server", "en.xhtml")
        val settings = PreparedVoiceSettings(SUPERTONIC, null, 2f, 1f)
        assertEquals(ST_EN_PRECAP, cache.key(SUPERTONIC, null, 2f, 1f, ENGLISH))
        prepare(id, settings, listOf(ST_EN_PRECAP))

        val playable = generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, listOf(ENGLISH), "en-US")

        assertEquals(listOf<String?>(ST_EN_PRECAP), playable?.keys)
        assertEquals(2f, playable?.synthesisRate)
    }

    @Test
    fun `a French Supertonic chapter prepared before this change matches neither the capped nor the fallback key`() = runTest {
        val capped = PreparedChapterId("book", "server", "fr-capped.xhtml")
        val precap = PreparedChapterId("book", "server", "fr-precap.xhtml")
        val settings = PreparedVoiceSettings(SUPERTONIC, null, 2f, 1f)
        // The keys main made for this text: without the language, capped at 1.5 and at 2.0.
        prepare(capped, settings, listOf(cache.key(SUPERTONIC, null, 1.5f, 1f, FRENCH)))
        assertEquals(ST_FR_PRECAP, cache.key(SUPERTONIC, null, 2f, 1f, FRENCH))
        prepare(precap, settings, listOf(ST_FR_PRECAP))

        for (id in listOf(capped, precap)) {
            val playable = generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, listOf(FRENCH), "fr")
            assertEquals(listOf<String?>(null), playable?.keys, id.chapterHref)
        }
        // A chapter prepared with this run's keys plays.
        val fresh = PreparedChapterId("book", "server", "fr-new.xhtml")
        val freshKey = generator.preparedKeyFor(FRENCH, settings, "fr")
        prepare(fresh, settings, listOf(freshKey))
        assertEquals(
            listOf<String?>(freshKey),
            generator.preparedChapterForPlayback(fresh.bookId, fresh.serverId, fresh.chapterHref, listOf(FRENCH), "fr")?.keys,
        )
    }

    private fun prepare(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>) {
        val store = TtsPreparedStore(File(root, "store"))
        store.begin(id, settings, keys)
        keys.forEach { key -> store.add(id, key, audio, 1_000L) }
        store.markComplete(id)
    }

    private companion object {
        const val SUPERTONIC = "supertonic:3"
        const val ENGLISH = "The war lasted from 1914 to 1918."
        const val FRENCH = "La guerre a duré de 1914 à 1918."
        const val ST_EN = "3679b01327386ba2d751439ffca89a31fa6c886c6af2973dd7cdf149cd3bd601"
        const val ST_EN_CAPPED = "40697e3ebcd299feec685e1574e85231a6a188f0a8f5533b2a68747f377a5622"
        const val ST_EN_PRECAP = "5ff76ce2c5cd99fe678a2f85c0062b8a292c8e0cb5bbfd79fb2fb68a5692745b"
        const val ST_FR_TEXT_NO_LANGUAGE = "badba16058cf3ab177e505fe64b8e23a0790c29d0cb14efa27e2768d70b8f57e"
        // This run's French key: the language joined after U+0000, which XML 1.0 forbids in book text.
        const val ST_FR = "71b1310668fdb11e90c689f68bd105631d49586c193df7856d6a1793a0a98037"
        const val ST_FR_PRECAP = "5e444e6d23e2c42c8a19b29f5ccd28d9bfea5d0dcf1537eab399d1ecfd223dd4"
        const val KOKORO_FR = "585dcfa3be8bdf8a6539f61c79cbe16838df43ccde7e3c57a08f4f071f797b60"
        const val SYSTEM_FR = "2bded7748b4d3ab0d7bd0ca6b95a275020d8baa034a04b8ce29247a2bf95ef0d"
    }
}
