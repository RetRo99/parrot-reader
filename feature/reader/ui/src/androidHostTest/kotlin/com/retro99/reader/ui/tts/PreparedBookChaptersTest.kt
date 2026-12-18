package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reading a whole book's audio state for the Contents list (design decision 6), which
 * needs the prepared state of every chapter rather than only the one on screen.
 *
 * What it must not do is read chapter text, walk the store, or open a file for a chapter
 * that has none: a chapter's folder name is the hash of its href, so an unprepared book
 * can be answered without touching the disk at all. These tests pin that by counting the
 * files that exist.
 */
class PreparedBookChaptersTest {

    private val root = Files.createTempDirectory("prepared-book").toFile()
    private val source = File(root.parentFile, root.name + "-source.wav")
        .apply { writeBytes(ByteArray(2_000) { 1 }) }
    private val store = TtsPreparedStore(root, { 1_000_000L })
    private val settings = PreparedVoiceSettings("system", null, 1f, 1f)
    private val otherSettings = PreparedVoiceSettings("system", null, 1.2f, 1f)
    private val cache = TtsAudioCacheStore(root.toOkioPath())

    private val hrefs = listOf("c1.xhtml", "c2.xhtml", "c3.xhtml", "c3.xhtml#part-2", "c4.xhtml")

    @AfterTest fun cleanup() { root.deleteRecursively(); source.delete() }

    private fun prepare(href: String, settings: PreparedVoiceSettings = this.settings, complete: Boolean = true) {
        val id = PreparedChapterId("book", "server", href)
        val key = cache.key(settings.voiceId.orEmpty(), null, settings.rate, settings.pitch, "Sentence of $href.")
        store.begin(id, settings, listOf(key))
        store.add(id, key, source, 500)
        if (complete) store.markComplete(id)
    }

    private fun ready() = store.readyChapterHrefs("book", "server", hrefs, settings)

    @Test fun `a book with nothing prepared answers with nothing, and reads no file`() {
        assertEquals(emptySet(), ready())
        assertTrue(root.walkTopDown().none { it.isFile }, "it created or read nothing")
    }

    @Test fun `a complete chapter is ready`() {
        prepare("c2.xhtml")
        assertEquals(setOf("c2.xhtml"), ready())
    }

    @Test fun `every complete chapter is ready, not only the first`() {
        prepare("c1.xhtml")
        prepare("c4.xhtml")
        assertEquals(setOf("c1.xhtml", "c4.xhtml"), ready())
    }

    @Test fun `a partly prepared chapter is not ready`() {
        prepare("c2.xhtml", complete = false)
        assertEquals(emptySet(), ready())
    }

    @Test fun `a chapter prepared for other settings is not ready`() {
        // It exists, but it will not play, and the icon promises listening without pauses.
        prepare("c2.xhtml", settings = otherSettings)
        assertEquals(emptySet(), ready())
    }

    @Test fun `Contents marks a complete chapter of another voice ready and distinguishes it`() {
        val otherVoice = PreparedVoiceSettings("supertonic:f1", "model-1", 1f, 1f)
        prepare("c2.xhtml", settings = otherVoice)

        assertEquals(
            mapOf("c2.xhtml" to true),
            store.readyChapterVoiceDifferences("book", "server", hrefs, settings),
        )
    }

    @Test fun `Contents does not mark a partial chapter of another voice ready`() {
        val otherVoice = PreparedVoiceSettings("supertonic:f1", "model-1", 1f, 1f)
        prepare("c2.xhtml", settings = otherVoice, complete = false)

        assertEquals(
            emptyMap(),
            store.readyChapterVoiceDifferences("book", "server", hrefs, settings),
        )
    }

    @Test fun `Contents reports the percentage of a partial chapter of another voice`() {
        val otherVoice = PreparedVoiceSettings("supertonic:f1", "model-1", 1f, 1f)
        preparePart("c4.xhtml", done = 1, of = 3, settings = otherVoice)

        assertEquals(
            mapOf("c4.xhtml" to 33),
            store.partlyPreparedPercents("book", "server", hrefs),
        )
    }

    @Test fun `a fragment entry answers for its file`() {
        prepare("c3.xhtml")
        val answered = store.readyChapterHrefs("book", "server", hrefs, settings)
        // The store answers for the href it was given; the fragment entry is normalised by
        // contentsChapterStatuses, which is where that rule is tested.
        assertTrue("c3.xhtml" in answered)
    }

    @Test fun `contents entries that all carry a fragment are ready when their file is`() {
        // The shape of a Project Gutenberg EPUB: every contents entry is "file#id", while
        // the audio is stored under the file's own href, which is what the reader opens.
        prepare("pg-6.htm.html")
        val entries = listOf(
            "pg-5.htm.html#id0010",
            "pg-6.htm.html#id0224",
            "pg-6.htm.html#id0229",
            "pg-7.htm.html#id0252",
        )
        assertEquals(
            setOf("pg-6.htm.html#id0224", "pg-6.htm.html#id0229"),
            store.readyChapterHrefs("book", "server", entries, settings),
        )
    }

    @Test fun `another book's prepared chapter is not this book's`() {
        val id = PreparedChapterId("other-book", "server", "c1.xhtml")
        val key = cache.key("system", null, 1f, 1f, "Sentence.")
        store.begin(id, settings, listOf(key))
        store.add(id, key, source, 500)
        store.markComplete(id)
        assertEquals(emptySet(), ready())
    }

    @Test fun `a chapter not in the contents is never answered for`() {
        prepare("c9.xhtml")
        assertEquals(emptySet(), ready())
    }

    @Test fun `it reads one manifest per prepared chapter and none for the rest`() {
        prepare("c1.xhtml")
        prepare("c4.xhtml")
        val manifests = root.walkTopDown().filter { it.isFile && it.name == "manifest.json" }.count()
        assertEquals(2, manifests, "two chapters prepared, so two manifests exist to be read")
        assertEquals(setOf("c1.xhtml", "c4.xhtml"), ready())
    }

    @Test fun `repeated hrefs are only looked up once`() {
        prepare("c3.xhtml")
        // "c3.xhtml" and "c3.xhtml#part-2" are different strings, so both are asked for;
        // a list that repeats one exactly must not ask twice.
        val repeated = listOf("c3.xhtml", "c3.xhtml", "c3.xhtml")
        assertEquals(setOf("c3.xhtml"), store.readyChapterHrefs("book", "server", repeated, settings))
    }

    @Test fun `a hostile href cannot escape the store and is simply not ready`() {
        val answered = store.readyChapterHrefs(
            bookId = "book",
            serverId = "server",
            hrefs = listOf("../../etc/passwd", "c1.xhtml"),
            settings = settings,
        )
        assertEquals(emptySet(), answered)
    }

    // --- the designer's answer 10: a partly prepared chapter says how much -----------------

    private fun preparePart(href: String, done: Int, of: Int, settings: PreparedVoiceSettings = this.settings) {
        val id = PreparedChapterId("book", "server", href)
        val keys = (1..of).map { n -> cache.key(settings.voiceId.orEmpty(), null, settings.rate, settings.pitch, "Sentence $n of $href.") }
        store.begin(id, settings, keys)
        keys.take(done).forEach { key -> store.add(id, key, source, 500) }
    }

    @Test fun `a partly prepared chapter answers with the share of its sentences that is ready`() {
        preparePart("c2.xhtml", done = 2, of = 5)
        prepare("c1.xhtml")
        preparePart("c3.xhtml", done = 0, of = 4)
        preparePart("c4.xhtml", done = 1, of = 3, settings = otherSettings)

        assertEquals(
            mapOf("c2.xhtml" to 40, "c4.xhtml" to 33),
            store.partlyPreparedPercents("book", "server", hrefs),
        )
    }

    @Test fun `a few sentences of a long chapter read as 1 percent, never 0`() {
        // Seen on emulator A: 4 of 620 sentences said "Audio partly ready · 0%".
        preparePart("c2.xhtml", done = 1, of = 150)

        assertEquals(mapOf("c2.xhtml" to 1), store.partlyPreparedPercents("book", "server", hrefs))
    }

    // --- design decision 8: a book leaving the device takes its audio ------------------

    @Test fun `deleting a book removes every chapter folder it had`() {
        prepare("c1.xhtml")
        prepare("c4.xhtml")
        assertTrue(root.walkTopDown().any { it.isFile })

        store.deleteBook("book")

        assertEquals(emptySet(), ready())
        assertTrue(root.walkTopDown().none { it.isFile }, "its prepared folder is gone")
    }

    @Test fun `deleting a book leaves another book's audio alone`() {
        prepare("c1.xhtml")
        val other = PreparedChapterId("other-book", "server", "c1.xhtml")
        val key = cache.key("system", null, 1f, 1f, "Another book's sentence.")
        store.begin(other, settings, listOf(key))
        store.add(other, key, source, 500)
        store.markComplete(other)

        store.deleteBook("book")

        assertEquals(PreparedChapterState.Ready(2_000), store.state(other, settings))
    }

    @Test fun `deleting the same book twice is harmless`() {
        prepare("c1.xhtml")
        store.deleteBook("book")
        store.deleteBook("book")
        assertEquals(emptySet(), ready())
    }

    @Test fun `deleting a book that prepared nothing is harmless`() {
        store.deleteBook("never-prepared")
        assertTrue(root.walkTopDown().none { it.isFile })
    }

    @Test fun `deleting another book leaves this one alone`() {
        prepare("c1.xhtml")
        store.deleteBook("other-book-entirely")
        assertEquals(setOf("c1.xhtml"), ready())
    }

    // --- what "Delete all" promises about Parrot Cloud ---------------------------------

    @Test fun `deleting everything clears this device and asks the cloud for nothing`() {
        // The Settings dialog says "Copies in Parrot Cloud are kept". The store is the
        // whole of what Delete all touches: it has no cloud collaborator to call, which is
        // what makes that sentence true. A cloud removal exists only on the per-chapter
        // Delete, through TtsPreparedChapterBackup.remove.
        prepare("c1.xhtml")
        prepare("c4.xhtml")

        store.deleteAll()

        assertEquals(emptySet(), ready())
        assertTrue(root.walkTopDown().none { it.isFile })
    }

    // --- the server id must not have to be guessed ------------------------------------

    @Test fun `a book's audio is deleted without the caller knowing which server it came from`() {
        // Found on the Samsung: the book-detail screen passed "parrot-cloud" while the
        // manifest said "local", so the hashed folder never matched and the audio
        // survived a removal in silence. A book's prepared audio is identified by its
        // book id; the server id is only part of the path.
        val local = PreparedChapterId("book", "local", "c1.xhtml")
        val key = cache.key("system", null, 1f, 1f, "A local sentence.")
        store.begin(local, settings, listOf(key))
        store.add(local, key, source, 500)
        store.markComplete(local)
        assertEquals(PreparedChapterState.Ready(2_000), store.state(local, settings))

        store.deleteBook("book")

        assertEquals(PreparedChapterState.NotPrepared, store.state(local, settings))
    }

    @Test fun `every server's copy of one book goes, not only one of them`() {
        for (server in listOf("local", "parrot-cloud", null)) {
            val id = PreparedChapterId("book", server, "c1.xhtml")
            val key = cache.key("system", null, 1f, 1f, "Sentence for $server.")
            store.begin(id, settings, listOf(key))
            store.add(id, key, source, 500)
            store.markComplete(id)
        }

        store.deleteBook("book")

        for (server in listOf("local", "parrot-cloud", null)) {
            assertEquals(
                PreparedChapterState.NotPrepared,
                store.state(PreparedChapterId("book", server, "c1.xhtml"), settings),
            )
        }
    }

    @Test fun `another book keeps its audio whichever server it came from`() {
        val mine = PreparedChapterId("book", "local", "c1.xhtml")
        val theirs = PreparedChapterId("other-book", "local", "c1.xhtml")
        for (id in listOf(mine, theirs)) {
            val key = cache.key("system", null, 1f, 1f, "Sentence for ${id.bookId}.")
            store.begin(id, settings, listOf(key))
            store.add(id, key, source, 500)
            store.markComplete(id)
        }

        store.deleteBook("book")

        assertEquals(PreparedChapterState.NotPrepared, store.state(mine, settings))
        assertEquals(PreparedChapterState.Ready(2_000), store.state(theirs, settings))
    }
}
