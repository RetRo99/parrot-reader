package com.retro99.reader.ui.anki

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.Source
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The .apkg an Android phone makes, opened the way Anki opens it: unzipped with java.util.zip, its
 * collection read with SQLite, its media map and files checked name by name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AnkiPackageTest {

    private val root: File = Files.createTempDirectory("anki-package").toFile()
    private val voice = AnkiVoice("kokoro:0", 1f, 1f)

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun speaker(bytes: (String) -> ByteArray = { "audio:$it".encodeToByteArray() }) = AnkiClipSource { text, _ ->
        val file = File(root, "clips/${text.hashCode()}.m4a").apply { parentFile.mkdirs(); writeBytes(bytes(text)) }
        AnkiClip(file.toOkioPath(), temporary = true)
    }

    private fun builder(clips: AnkiClipSource, fileSystem: FileSystem = FileSystem.SYSTEM) =
        AnkiDeckBuilder(clips, AndroidAnkiCollectionWriter(), fileSystem, { 1_700_000_000_000L })

    private suspend fun make(words: List<com.retro99.saved.domain.SavedItemsExport.AnkiWord>, clips: AnkiClipSource = speaker(), fileSystem: FileSystem = FileSystem.SYSTEM): File {
        val out = File(root, "out/deck.apkg").toOkioPath()
        assertIs<AnkiBuild.Built>(builder(clips, fileSystem).build(words, voice, File(root, "work").toOkioPath(), out) { _, _ -> })
        return out.toFile()
    }

    private fun collectionOf(apkg: File): SQLiteDatabase {
        val extracted = File(root, "extracted.anki2")
        ZipFile(apkg).use { zip -> zip.getInputStream(zip.getEntry("collection.anki2")).use { it.copyTo(extracted.outputStream()) } }
        return SQLiteDatabase.openDatabase(extracted.path, null, SQLiteDatabase.OPEN_READONLY)
    }

    @Test
    fun `the package unzips to the collection the media map and numbered media files`() = runTest {
        val apkg = make(listOf(ankiWord("mouse"), ankiWord("cat", sentence = null), ankiWord("dog")))

        ZipFile(apkg).use { zip ->
            assertEquals(listOf("collection.anki2", "media", "0", "1"), zip.entries().toList().map { it.name })
            val map = Json.parseToJsonElement(zip.getInputStream(zip.getEntry("media")).readBytes().decodeToString()).jsonObject
            assertEquals(setOf("0", "1"), map.keys)
            assertEquals("audio:The mouse was here.", zip.getInputStream(zip.getEntry("0")).readBytes().decodeToString())
            assertEquals("audio:The dog was here.", zip.getInputStream(zip.getEntry("1")).readBytes().decodeToString())
            assertTrue(map.values.all { Regex("parrot-[0-9a-f]{16}\\.m4a").matches(it.jsonPrimitive.content) })
        }
    }

    @Test
    fun `the collection is a plain SQLite file with Anki's tables and indexes`() = runTest {
        val apkg = make(listOf(ankiWord("mouse")))
        val header = ZipFile(apkg).use { zip -> zip.getInputStream(zip.getEntry("collection.anki2")).readNBytes(100) }

        assertEquals("SQLite format 3\u0000", header.copyOfRange(0, 16).decodeToString())
        assertEquals(listOf<Byte>(1, 1), header.copyOfRange(18, 20).toList(), "journal mode, not WAL: one file")
        collectionOf(apkg).use { db ->
            val objects = db.rawQuery("select name from sqlite_master where name not like 'sqlite_%' order by name", null).use { c ->
                generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
            }
            assertEquals(
                listOf("col", "cards", "graves", "notes", "revlog").sorted() +
                    listOf("ix_cards_nid", "ix_cards_sched", "ix_cards_usn", "ix_notes_csum", "ix_notes_usn", "ix_revlog_cid", "ix_revlog_usn"),
                objects.sortedBy { if (it.startsWith("ix_")) "z$it" else it },
            )
            db.rawQuery("pragma integrity_check", null).use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        }
        assertEquals(emptyList(), root.walkTopDown().filter { it.name.endsWith("-journal") || it.name.endsWith("-wal") }.toList())
    }

    @Test
    fun `the notes hold the fields in order and the cards point at them`() = runTest {
        val apkg = make(listOf(ankiWord("mouse", back = "a small rodent"), ankiWord("cat", sentence = null)))

        collectionOf(apkg).use { db ->
            val notes = db.rawQuery("select id, guid, mid, flds, sfld, csum, tags from notes order by id", null).use { c ->
                generateSequence { if (c.moveToNext()) listOf(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3), c.getString(4), c.getLong(5), c.getString(6)) else null }.toList()
            }
            assertEquals(2, notes.size)
            val fields = notes.map { (it[3] as String).split('\u001f') }
            val mediaName = ZipFile(apkg).use { zip -> Json.parseToJsonElement(zip.getInputStream(zip.getEntry("media")).readBytes().decodeToString()).jsonObject.getValue("0").jsonPrimitive.content }
            assertEquals(listOf("mouse", "a small rodent", "The mouse was here.", "The Book", "[sound:$mediaName]"), fields[0])
            assertEquals(listOf("cat", "a thing", "", "The Book", ""), fields[1])
            assertEquals(listOf("mouse", "cat"), notes.map { it[4] })
            assertEquals(AnkiCollection.MODEL_ID, notes[0][2])
            assertEquals(AnkiCollection.checksum("mouse"), notes[0][5])
            assertEquals(" parrot ", notes[0][6])

            val cards = db.rawQuery("select nid, did, ord, type, queue from cards order by id", null).use { c ->
                generateSequence { if (c.moveToNext()) listOf(c.getLong(0), c.getLong(1), c.getInt(2), c.getInt(3), c.getInt(4)) else null }.toList()
            }
            assertEquals(notes.map { it[0] }, cards.map { it[0] })
            assertTrue(cards.all { it[2] == 0 && it[3] == 0 && it[4] == 0 }, "one new card per note, template 0")

            db.rawQuery("select ver, models, decks, conf from col", null).use { c ->
                c.moveToFirst()
                assertEquals(11, c.getInt(0))
                val model = Json.parseToJsonElement(c.getString(1)).jsonObject.getValue(AnkiCollection.MODEL_ID.toString()).jsonObject
                assertEquals(5, model.getValue("flds").jsonArray.size)
                val deckId = cards[0][1].toString()
                assertEquals("Parrot::The Book", Json.parseToJsonElement(c.getString(2)).jsonObject.getValue(deckId).jsonObject.getValue("name").jsonPrimitive.content)
            }
        }
    }

    @Test
    fun `HTML escaping and quotes survive the package round trip`() = runTest {
        val apkg = make(listOf(ankiWord("a<b & \"c\" 'd'", sentence = "say \"hi\"\t<i>x</i>\nnext; DROP TABLE notes;--")))

        collectionOf(apkg).use { db ->
            db.rawQuery("select flds from notes", null).use { c ->
                c.moveToFirst()
                val fields = c.getString(0).split('\u001f')
                assertEquals("a&lt;b &amp; &quot;c&quot; &#39;d&#39;", fields[0])
                assertEquals("say &quot;hi&quot; &lt;i&gt;x&lt;/i&gt;<br>next; DROP TABLE notes;--", fields[2])
            }
            db.rawQuery("select count(*) from notes", null).use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        }
    }

    @Test
    fun `a word without a sentence has an empty audio field and the package has no audio for it`() = runTest {
        val apkg = make(listOf(ankiWord("cat", sentence = null)))

        ZipFile(apkg).use { zip -> assertEquals(listOf("collection.anki2", "media"), zip.entries().toList().map { it.name }) }
        collectionOf(apkg).use { db ->
            db.rawQuery("select flds from notes", null).use { c ->
                c.moveToFirst()
                assertFalse("[sound:" in c.getString(0))
                assertEquals("", c.getString(0).split('\u001f')[4])
            }
        }
    }

    @Test
    fun `two thousand words are packed one file at a time and every note is in the collection`() = runTest {
        val tracking = OpenBytesTracker(FileSystem.SYSTEM)
        val words = (1..2_000).map { ankiWord("word$it", sentence = "Sentence number $it.") }
        val clipSize = 100_000
        val apkg = make(words, speaker { ByteArray(clipSize) { 7 } }, tracking)

        assertTrue(apkg.length() > 2_000L * clipSize, "all the audio is in the package: ${apkg.length()}")
        // One whole file at a time: the largest is the collection (about 300 bytes a note), never the sum of 200 MB of audio.
        val collectionSize = ZipFile(apkg).use { zip -> zip.getEntry("collection.anki2").size }
        assertTrue(tracking.peakOpenBytes <= maxOf(collectionSize, clipSize.toLong()), "peak bytes open at once ${tracking.peakOpenBytes}")
        // Nothing is read ahead and kept: no audio is read before the package starts being written.
        assertEquals(0L, tracking.readBeforePackageWrite, "bytes read before the package was opened for writing")
        ZipFile(apkg).use { zip -> assertEquals(2_002, zip.size()) }
        collectionOf(apkg).use { db ->
            db.rawQuery("select count(*) from notes", null).use { c -> c.moveToFirst(); assertEquals(2_000, c.getInt(0)) }
            db.rawQuery("select count(*) from cards", null).use { c -> c.moveToFirst(); assertEquals(2_000, c.getInt(0)) }
        }
    }

    /** Counts the bytes of the files open for reading at once. */
    private class OpenBytesTracker(delegate: FileSystem) : ForwardingFileSystem(delegate) {
        private var open = 0L
        var peakOpenBytes = 0L
            private set
        private var totalRead = 0L
        var readBeforePackageWrite = -1L
            private set

        override fun sink(file: Path, mustCreate: Boolean): okio.Sink {
            if (file.name.endsWith(".part") && readBeforePackageWrite < 0) readBeforePackageWrite = totalRead
            return super.sink(file, mustCreate)
        }

        override fun source(file: Path): Source {
            val size = metadataOrNull(file)?.size ?: 0L
            open += size
            totalRead += size
            peakOpenBytes = maxOf(peakOpenBytes, open)
            val source = super.source(file)
            return object : Source by source {
                private var closed = false
                override fun close() {
                    if (!closed) open -= size
                    closed = true
                    source.close()
                }
            }
        }
    }
}
