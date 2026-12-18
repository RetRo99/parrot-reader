package com.retro99.reader.ui.tts

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * RA-62 review round 2: a non-English Supertonic chapter prepared before the book language
 * reached Supertonic was made with <en> and the English rules, so it must count as not
 * prepared and be made again. English, no-language, Kokoro and system chapters are untouched.
 */
class BookLanguagePreparedStateTest {
    private val root = createTestDirectory("book-language-state")
    private val audio = (root.parent!! / (root.name + "-audio.m4a")).apply { writeBytes(ByteArray(1_000) { 1 }) }
    private val store = testPreparedStore(root)
    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val supertonic = PreparedVoiceSettings(SUPERTONIC, "model-1", 1f, 1f)
    private val key = "a".repeat(64)

    @AfterTest fun cleanup() { root.deleteRecursively(); audio.deleteQuietly() }

    @Test fun `the settings language is the Supertonic key language`() {
        assertNull(supertonic.forBook("en-GB").language)
        assertNull(supertonic.forBook(null).language)
        assertEquals("fr", supertonic.forBook("fr-FR").language)
        assertNull(PreparedVoiceSettings("kokoro:ff_siwis", "k", 1f, 1f).forBook("fr").language)
        assertNull(PreparedVoiceSettings("system:fr-FR", null, 1f, 1f).forBook("fr").language)
    }

    @Test fun `an old French Supertonic chapter is not ready and is prepared again`() {
        prepare(supertonic)

        val state = store.state(id, supertonic.forBook("fr"))

        assertEquals(PreparedChapterState.NotPrepared, state)
        assertFalse(automaticPreparationMustSkip(state, preparedAutomatically = true))
        assertFalse(automaticPreparationMustSkip(state, preparedAutomatically = false))
        assertTrue(store.readyChapterHrefs(id.bookId, id.serverId, listOf(id.chapterHref), supertonic.forBook("fr")).isEmpty())
        assertTrue(store.readyChapterVoiceDifferences(id.bookId, id.serverId, listOf(id.chapterHref), supertonic.forBook("fr")).isEmpty())
    }

    @Test fun `an English Supertonic chapter stays ready`() {
        prepare(supertonic)

        assertEquals(PreparedChapterState.Ready(1_000), store.state(id, supertonic.forBook("en")))
        assertEquals(PreparedChapterState.Ready(1_000), store.state(id, supertonic.forBook(null)))
    }

    @Test fun `a French chapter prepared with its language is ready and records it`() {
        prepare(supertonic.forBook("fr"))

        assertEquals(PreparedChapterState.Ready(1_000), store.state(id, supertonic.forBook("fr")))
        assertTrue((store.chapterDirectory(id) / "manifest.json").readText().contains("\"language\":\"fr\""))
    }

    @Test fun `an English manifest is written exactly as before with no language field`() {
        prepare(supertonic)

        assertFalse((store.chapterDirectory(id) / "manifest.json").readText().contains("language"))
    }

    @Test fun `cloud paths keep the English one and give French its own`() {
        val archive = TtsPreparedChapterArchive()

        assertEquals(EN_PATH, archive.relativePath(HREF, supertonic))
        assertEquals(EN_PATH, archive.relativePath(HREF, supertonic.forBook("en-US")))
        assertNotEquals(EN_PATH, archive.relativePath(HREF, supertonic.forBook("fr")))
    }

    private fun prepare(settings: PreparedVoiceSettings) {
        store.begin(id, settings, listOf(key))
        store.add(id, key, audio, 1_000)
        store.markComplete(id)
    }

    private companion object {
        const val SUPERTONIC = "supertonic:3"
        const val HREF = "ch.xhtml"
        // Computed from main's settingsKey for SUPERTONIC, "model-1", rate 1, pitch 1.
        const val EN_PATH = "tts-prepared/f26c506472e0aa5a4154b485c1f7cf1cffeb5d9f4f36995e086eb15825259763/" +
            "68bbfa1c941dbd3cc334bc926a93d082cec826de928ef6e200485730a5782666.zip"
    }
}
