package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.openRandomAccessSource
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import okio.FileSystem
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The prepared-chapter archive, the same on Android and iPhone. */
class TtsPreparedChapterArchiveTest {
    private val root = createTestDirectory("prepared-archive")
    private val archive = TtsPreparedChapterArchive()
    private val id = PreparedChapterId("book-1", "local", "chapter-1.xhtml")
    private val settings = PreparedVoiceSettings("system", null, 1f, 1f)
    private val keys = TtsAudioCacheStore(root).let { cache ->
        listOf("One sentence.", "Another sentence.").map { cache.key("system", null, 1f, 1f, it) }
    }
    private val out = (root / "out").also { systemFileSystem.createDirectories(it) }

    @AfterTest fun cleanup() { root.deleteTestTree() }

    /** A chapter folder exactly as the preparation job leaves it: the manifest and one file per key. */
    private fun chapter(
        sentences: List<Pair<String, Int>> = listOf(keys[0] to 1_200, keys[1] to 1_800),
        complete: Boolean = true,
        folder: Path = root / "store" / "chapter",
    ): Path {
        val entries = sentences.mapIndexed { index, (key, size) ->
            PreparedSentenceEntry(key, durationMs = 1_500L + 500L * index, bytes = size.toLong())
        }
        (folder / "manifest.json").writeBytes(
            Json.encodeToString(
                PreparedChapterManifest(
                    bookId = id.bookId, serverId = id.serverId, chapterHref = id.chapterHref,
                    voiceId = settings.voiceId, modelVersion = settings.modelVersion,
                    rate = settings.rate, pitch = settings.pitch, createdTimeMs = 1_000_000,
                    sentences = entries, complete = complete, totalBytes = entries.sumOf { it.bytes },
                ),
            ).encodeToByteArray(),
        )
        sentences.forEachIndexed { index, (key, size) ->
            (folder / "$key.m4a").writeBytes(ByteArray(size) { (index + 1).toByte() })
        }
        return folder
    }

    private fun packed(): PreparedArchiveResult.Packed =
        assertIs<PreparedArchiveResult.Packed>(archive.pack(chapter(), out / "chapter.zip"))

    // -----------------------------------------------------------------------
    // The name
    // -----------------------------------------------------------------------

    @Test fun `cloud copies made under format version 2 chopped AAC RA-18 are not the current path`() {
        // sha256 of the version-2 settings key for ("system", null, 1f, 1f).
        val chapter = "chapter-1.xhtml"
        assertFalse(
            archive.relativePath(chapter, settings) ==
                archive.chapterPathPrefix(chapter) + "25edcb849ca7a91d70e56031d7336e4c0c362e57f82f82d696aec6ce14d2d69f.zip",
        )
    }

    @Test fun `the relative path is two hashes and carries no title or href`() {
        val path = archive.relativePath("Chapter One: The Beginning.xhtml", settings)
        assertTrue(
            path.matches(Regex("tts-prepared/[0-9a-f]{64}/[0-9a-f]{64}\\.zip")),
            "server constraint requires two hashes, got $path",
        )
        assertFalse(path.contains("Chapter"), "the href must not appear in the path")
        assertFalse(path.contains("Beginning"))
    }

    @Test fun `the same chapter with other settings is a different path`() {
        val slower = settings.copy(rate = 1.5f)
        assertEquals(
            archive.relativePath("chapter-1.xhtml", settings).substringBeforeLast('/'),
            archive.relativePath("chapter-1.xhtml", slower).substringBeforeLast('/'),
            "the chapter part is the chapter href only",
        )
        assertFalse(
            archive.relativePath("chapter-1.xhtml", settings) ==
                archive.relativePath("chapter-1.xhtml", slower),
            "other settings must be a different file",
        )
    }

    // -----------------------------------------------------------------------
    // Packing
    // -----------------------------------------------------------------------

    @Test fun `a complete chapter packs the manifest and one file per sentence`() {
        val result = packed()
        assertTrue(result.file.exists() && result.sizeBytes > 0)
        assertEquals(result.file.length(), result.sizeBytes)
        assertEquals(listOf("manifest.json", "${keys[0]}.m4a", "${keys[1]}.m4a"), entries(result.file).map { it.first })
    }

    @Test fun `the audio is stored and never recompressed`() {
        val result = packed()
        val stored = entries(result.file).toMap()
        assertEquals(listOf(ZipArchive.METHOD_STORED), stored.values.map { it.method }.distinct())
        assertEquals(1_200L, stored.getValue("${keys[0]}.m4a").compressedSize)
        assertEquals(1_800L, stored.getValue("${keys[1]}.m4a").compressedSize)
        assertTrue(
            result.sizeBytes > 3_000,
            "a stored archive is at least the audio payload, got ${result.sizeBytes}",
        )
    }

    @Test fun `packing the same chapter again gives the same bytes`() {
        val first = packed().file.readBytes()
        val again = assertIs<PreparedArchiveResult.Packed>(
            archive.pack(root / "store" / "chapter", out / "again.zip"),
        )
        assertContentEquals(first, again.file.readBytes())
    }

    @Test fun `an incomplete chapter is never packed`() {
        val folder = chapter(listOf(keys[0] to 1_200), complete = false)
        assertEquals(
            PreparedArchiveResult.Rejected(PreparedArchiveRejection.CHAPTER_INCOMPLETE),
            archive.pack(folder, out / "partial.zip"),
        )
        assertFalse((out / "partial.zip").exists(), "nothing is written for a partial chapter")
    }

    @Test fun `packing never includes staging or stray files`() {
        val folder = chapter()
        (folder / "audio-99.part").writeBytes(ByteArray(10))
        (folder / "notes.txt").writeBytes(ByteArray(10))
        val result = assertIs<PreparedArchiveResult.Packed>(archive.pack(folder, out / "clean.zip"))
        assertEquals(setOf("manifest.json", "${keys[0]}.m4a", "${keys[1]}.m4a"), entries(result.file).map { it.first }.toSet())
    }

    @Test fun `a duplicate key shares one audio file in the archive`() {
        val folder = chapter(listOf(keys[0] to 1_200, keys[1] to 1_800, keys[0] to 1_200))
        val result = assertIs<PreparedArchiveResult.Packed>(archive.pack(folder, out / "dup.zip"))
        assertEquals(listOf("manifest.json", "${keys[0]}.m4a", "${keys[1]}.m4a"), entries(result.file).map { it.first })
    }

    // -----------------------------------------------------------------------
    // The round trip
    // -----------------------------------------------------------------------

    @Test fun `F5d B - a copy uploaded with priming keys installs without them`() {
        val folder = chapter()
        val legacy = (folder / "manifest.json").readText()
            .replace(Regex("\"bytes\":(\\d+)"), "\"bytes\":$1,\"encoder\":\"c2.android.aac.encoder\",\"primingUs\":85333")
        assertTrue(legacy.contains("primingUs"))
        val zip = out / "legacy.zip"
        systemFileSystem.write(zip) {
            writeStoredZip(listOf<Pair<String, () -> ByteArray>>("manifest.json" to { legacy.encodeToByteArray() }) +
                keys.map { key -> "$key.m4a" to { (folder / "$key.m4a").readBytes() } })
        }
        val target = root / "installed" / "legacy"
        assertIs<PreparedArchiveResult.Installed>(archive.unpack(zip, id, target))
        assertFalse((target / "manifest.json").readText().contains("priming"), "older readers and iPhone never see the priming")
    }

    @Test fun `a packed chapter unpacks into a playable chapter`() {
        val result = packed()
        val target = root / "installed" / "chapter"
        val installed = assertIs<PreparedArchiveResult.Installed>(archive.unpack(result.file, id, target))
        assertEquals(keys, installed.manifest.sentences.map { it.key })
        assertTrue(installed.manifest.complete)
        assertContentEquals(ByteArray(1_200) { 1 }, (target / "${keys[0]}.m4a").readBytes())
        assertContentEquals(ByteArray(1_800) { 2 }, (target / "${keys[1]}.m4a").readBytes())
        assertEquals(
            listOf(1_500L, 2_000L),
            installed.manifest.sentences.map { it.durationMs },
            "durations survive, so the chapter timeline is right",
        )
    }

    @Test fun `a deflated archive unpacks byte-identical`() {
        val target = root / "deflated" / "chapter"
        val installed = assertIs<PreparedArchiveResult.Installed>(
            archive.unpack(fixture("deflated.zip", DEFLATED_FIXTURE), id, target),
        )
        assertEquals(listOf(FIXTURE_KEY_A, FIXTURE_KEY_B), installed.manifest.sentences.map { it.key })
        assertContentEquals(fixtureAudioA(), (target / "$FIXTURE_KEY_A.m4a").readBytes())
        assertContentEquals(fixtureAudioB(), (target / "$FIXTURE_KEY_B.m4a").readBytes())
    }

    @Test fun `a truncated deflate stream is refused and leaves nothing behind`() {
        val target = root / "truncated-deflate" / "chapter"
        assertEquals(
            PreparedArchiveResult.Rejected(PreparedArchiveRejection.UNREADABLE),
            archive.unpack(fixture("truncated-deflate.zip", TRUNCATED_DEFLATE_FIXTURE), id, target),
        )
        assertFalse(target.exists())
        assertTrue(leftovers().isEmpty(), "and leaves no staging folder: ${leftovers()}")
    }

    // -----------------------------------------------------------------------
    // Every check on unpack
    // -----------------------------------------------------------------------

    @Test fun `an entry that escapes the target folder is refused`() {
        val file = zip(
            "manifest.json" to manifestBytes(),
            "../escaped.m4a" to ByteArray(1_200) { 1 },
        )
        assertRejected(PreparedArchiveRejection.UNSAFE_ENTRY, file)
    }

    @Test fun `an absolute or nested entry name is refused`() {
        assertRejected(
            PreparedArchiveRejection.UNSAFE_ENTRY,
            zip("manifest.json" to manifestBytes(), "/etc/passwd" to ByteArray(4)),
        )
        assertRejected(
            PreparedArchiveRejection.UNSAFE_ENTRY,
            zip("manifest.json" to manifestBytes(), "nested/${keys[0]}.m4a" to ByteArray(4)),
        )
    }

    @Test fun `a file the manifest does not list is refused`() {
        val extra = TtsAudioCacheStore(root).key("system", null, 1f, 1f, "Not in this chapter.")
        val file = zip(
            "manifest.json" to manifestBytes(),
            "${keys[0]}.m4a" to ByteArray(1_200) { 1 },
            "${keys[1]}.m4a" to ByteArray(1_800) { 2 },
            "$extra.m4a" to ByteArray(10),
        )
        assertRejected(PreparedArchiveRejection.UNLISTED_ENTRY, file)
    }

    @Test fun `a file whose size does not match the manifest is refused`() {
        val file = zip(
            "manifest.json" to manifestBytes(),
            "${keys[0]}.m4a" to ByteArray(1_199) { 1 },
            "${keys[1]}.m4a" to ByteArray(1_800) { 2 },
        )
        assertRejected(PreparedArchiveRejection.SIZE_MISMATCH, file)
    }

    @Test fun `a chapter missing one of its sentences is refused`() {
        val file = zip(
            "manifest.json" to manifestBytes(),
            "${keys[0]}.m4a" to ByteArray(1_200) { 1 },
        )
        assertRejected(PreparedArchiveRejection.MISSING_ENTRY, file)
    }

    @Test fun `an archive over the size bound is refused`() {
        val small = TtsPreparedChapterArchive(maxBytes = 2_000)
        val result = small.unpack(packed().file, id, root / "bounded" / "chapter")
        assertEquals(PreparedArchiveResult.Rejected(PreparedArchiveRejection.TOO_LARGE), result)
        assertFalse((root / "bounded" / "chapter").exists())
    }

    @Test fun `an unknown manifest version is refused`() {
        val file = zip("manifest.json" to manifestBytes(version = PREPARED_MANIFEST_VERSION + 1))
        assertRejected(PreparedArchiveRejection.UNSUPPORTED_VERSION, file)
    }

    @Test fun `a manifest that is not the first entry is refused`() {
        val file = zip(
            "${keys[0]}.m4a" to ByteArray(1_200) { 1 },
            "manifest.json" to manifestBytes(),
        )
        assertRejected(PreparedArchiveRejection.MANIFEST_NOT_FIRST, file)
    }

    @Test fun `a manifest for another book or chapter is refused`() {
        val file = zip("manifest.json" to manifestBytes(bookId = "another-book"))
        assertRejected(PreparedArchiveRejection.IDENTITY_MISMATCH, file)
        val other = zip("manifest.json" to manifestBytes(chapterHref = "chapter-9.xhtml"))
        assertRejected(PreparedArchiveRejection.IDENTITY_MISMATCH, other)
    }

    @Test fun `the same entry twice is refused`() {
        val file = zip(
            "manifest.json" to manifestBytes(),
            "${keys[0]}.m4a" to ByteArray(1_200) { 1 },
            "${keys[0]}.m4a" to ByteArray(1_200) { 1 },
        )
        assertRejected(PreparedArchiveRejection.DUPLICATE_ENTRY, file)
    }

    @Test fun `a truncated archive leaves nothing behind`() {
        val full = packed().file.readBytes()
        val truncated = (out / "truncated.zip").also { it.writeBytes(full.copyOf(full.size / 2)) }
        val target = root / "truncated-target" / "chapter"
        assertIs<PreparedArchiveResult.Rejected>(archive.unpack(truncated, id, target))
        assertFalse(target.exists(), "a truncated archive installs nothing")
        assertTrue(leftovers().isEmpty(), "and leaves no staging folder: ${leftovers()}")
    }

    @Test fun `a file that is not a zip at all leaves nothing behind`() {
        val junk = (out / "junk.zip").also { it.writeBytes(ByteArray(5_000) { 9 }) }
        val target = root / "junk-target" / "chapter"
        assertIs<PreparedArchiveResult.Rejected>(archive.unpack(junk, id, target))
        assertFalse(target.exists())
        assertTrue(leftovers().isEmpty(), "and leaves no staging folder: ${leftovers()}")
    }

    @Test fun `a rejected archive does not disturb audio already installed`() {
        val good = packed()
        val target = root / "keep" / "chapter"
        assertIs<PreparedArchiveResult.Installed>(archive.unpack(good.file, id, target))
        val before = (target / "${keys[0]}.m4a").readBytes()

        val bad = zip(
            "manifest.json" to manifestBytes(),
            "${keys[0]}.m4a" to ByteArray(1_199) { 1 },
        )
        assertRejected(PreparedArchiveRejection.SIZE_MISMATCH, bad, target)
        assertContentEquals(before, (target / "${keys[0]}.m4a").readBytes())
        assertEquals(1_800L, (target / "${keys[1]}.m4a").length())
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private fun assertRejected(
        reason: PreparedArchiveRejection,
        file: Path,
        target: Path = root / "rejected-${file.name}" / "chapter",
    ) {
        val existedBefore = target.exists()
        assertEquals(PreparedArchiveResult.Rejected(reason), archive.unpack(file, id, target))
        if (!existedBefore) assertFalse(target.exists(), "a rejected archive installs nothing")
        assertTrue(leftovers().isEmpty(), "and leaves no staging folder: ${leftovers()}")
    }

    /** Any `.part`/staging directory the unpack forgot to remove. */
    private fun leftovers(): List<String> = systemFileSystem.listRecursively(root)
        .filter { it.name.contains(".part") || it.name.startsWith("unpack-") }
        .map { it.toString() }
        .toList()

    private fun manifestBytes(
        version: Int = PREPARED_MANIFEST_VERSION,
        bookId: String = id.bookId,
        chapterHref: String = id.chapterHref,
    ): ByteArray {
        val sentences = listOf(
            """{"key":"${keys[0]}","durationMs":1500,"bytes":1200}""",
            """{"key":"${keys[1]}","durationMs":2000,"bytes":1800}""",
        ).joinToString(",")
        return (
            """{"formatVersion":$version,"bookId":"$bookId","serverId":"${id.serverId}",""" +
                """"chapterHref":"$chapterHref","voiceId":"system","modelVersion":null,""" +
                """"rate":1.0,"pitch":1.0,"createdTimeMs":1000000,"sentences":[$sentences],""" +
                """"complete":true,"totalBytes":3000,"lastUsedTimeMs":null}"""
            ).encodeToByteArray()
    }

    /** A stored zip with exactly the entries given, in order, duplicates included. */
    private fun zip(vararg entries: Pair<String, ByteArray>): Path {
        val buffer = Buffer().apply { writeStoredZip(entries.map { (name, bytes) -> name to { bytes } }) }
        return (out / "crafted-${entries.map { it.first to it.second.size }.hashCode()}.zip")
            .also { it.writeBytes(buffer.readByteArray()) }
    }

    private fun fixture(name: String, base64: String): Path =
        (out / name).also { it.writeBytes(base64.decodeBase64()!!.toByteArray()) }

    /** Every directory entry, in order, read with the shared zip reader. */
    private fun entries(file: Path) = runInline {
        ZipArchive.open(openRandomAccessSource(file.toString())!!).use { zip ->
            zip.directoryEntries.map { it.name to it }
        }
    }

    private companion object {
        // Made with Python's zlib (raw DEFLATE, level 9): a manifest and two audio files, every
        // entry deflated. The truncated one cuts the second audio file's DEFLATE stream in half.
        const val FIXTURE_KEY_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val FIXTURE_KEY_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        fun fixtureAudioA() = ByteArray(4_000) { (it * 7 % 256).toByte() }
        fun fixtureAudioB() = ByteArray(3_000) { (it % 13).toByte() }
        const val DEFLATED_FIXTURE = "UEsDBBQAAAAIAAAAITxnerDo1gAAAMgBAAANAAAAbWFuaWZlc3QuanNvbqWQsW7DMAxE/4WzEthNigIeM6VDtjZL0UGWGdiIZBoUHdQw/O+l1DQpuuYm6ijqnTjDiThYOSLHjnqoNgZqovNrA1UuViUYiMgX5Ox5ctar5Vo7CPKe8aTu9bQq11+thNS/UOcwT8QpCga1AjXob6B+9N4AW0GoynVhYOjEtdfaMWqjeesCHqJ6RVYK0gv2DtX7mOGMk75vH5Qma0bNoaky6zmB6kkSZKvUxfyS6gf1j/RU/CFtEulTf05h8JiWIjyiASGxfvdz5yUPeBvlPd6Xkxa5fANQSwMEFAAAAAgAAAAhPIjiqwg1AQAAoA8AAEQAAABhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhLm00YWNg5xOVUdYytLB38w2JTsosKK9r7Zk8a+GK9dv2Hjl96eaD5+++/mHmEpSQV9M1sXbyDAiPS80prmrs6J82d8nqTTsPHD939c7jVx9//GfjFZFW0jQwt3P1CY5KzMgvq23pnjRzwfJ1W/ccPnXxxv1nb7/8ZuIUEJdT1TG2cvTwD4tNyS6qbGjvmzpn8aqNO/YfO3vl9qOXH77/Y+URllLU0DezdfEOikxIzyutae6aOGP+srVbdh86eeH6vadvPv9i5OAXk1XRNrJ0cPcLjUnOKqyob+udMnvRyg3b9x09c/nWwxfvv/1l4RaSVFDXM7Vx9gqMiE/LLalu6pwwfd7SNZt3HTxx/trdJ68//WQY9f+o/0f9P+r/Uf+P+n/U/6P+H/X/qP9H/T/q/1H/j/p/EPgfAFBLAwQUAAAACAAAACE8ui0xZCIAAAC4CwAARAAAAGJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmIubTRh7cc3AQAwDACgdE//emujB3xEyqW2Puba54aIiIiIiPyYB1BLAQIUABQAAAAIAAAAITxnerDo1gAAAMgBAAANAAAAAAAAAAAAAAAAAAAAAABtYW5pZmVzdC5qc29uUEsBAhQAFAAAAAgAAAAhPIjiqwg1AQAAoA8AAEQAAAAAAAAAAAAAAAAAAQEAAGFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWEubTRhUEsBAhQAFAAAAAgAAAAhPLotMWQiAAAAuAsAAEQAAAAAAAAAAAAAAAAAmAIAAGJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmIubTRhUEsFBgAAAAADAAMAHwEAABwDAAAAAA=="
        const val TRUNCATED_DEFLATE_FIXTURE = "UEsDBBQAAAAIAAAAITxnerDo1gAAAMgBAAANAAAAbWFuaWZlc3QuanNvbqWQsW7DMAxE/4WzEthNigIeM6VDtjZL0UGWGdiIZBoUHdQw/O+l1DQpuuYm6ijqnTjDiThYOSLHjnqoNgZqovNrA1UuViUYiMgX5Ox5ctar5Vo7CPKe8aTu9bQq11+thNS/UOcwT8QpCga1AjXob6B+9N4AW0GoynVhYOjEtdfaMWqjeesCHqJ6RVYK0gv2DtX7mOGMk75vH5Qma0bNoaky6zmB6kkSZKvUxfyS6gf1j/RU/CFtEulTf05h8JiWIjyiASGxfvdz5yUPeBvlPd6Xkxa5fANQSwMEFAAAAAgAAAAhPIjiqwg1AQAAoA8AAEQAAABhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhLm00YWNg5xOVUdYytLB38w2JTsosKK9r7Zk8a+GK9dv2Hjl96eaD5+++/mHmEpSQV9M1sXbyDAiPS80prmrs6J82d8nqTTsPHD939c7jVx9//GfjFZFW0jQwt3P1CY5KzMgvq23pnjRzwfJ1W/ccPnXxxv1nb7/8ZuIUEJdT1TG2cvTwD4tNyS6qbGjvmzpn8aqNO/YfO3vl9qOXH77/Y+URllLU0DezdfEOikxIzyutae6aOGP+srVbdh86eeH6vadvPv9i5OAXk1XRNrJ0cPcLjUnOKqyob+udMnvRyg3b9x09c/nWwxfvv/1l4RaSVFDXM7Vx9gqMiE/LLalu6pwwfd7SNZt3HTxx/trdJ68//WQY9f+o/0f9P+r/Uf+P+n/U/6P+H/X/qP9H/T/q/1H/j/p/EPgfAFBLAwQUAAAACAAAACE8ui0xZBEAAAC4CwAARAAAAGJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmIubTRh7cc3AQAwDACgdE//emujB3xQSwECFAAUAAAACAAAACE8Z3qw6NYAAADIAQAADQAAAAAAAAAAAAAAAAAAAAAAbWFuaWZlc3QuanNvblBLAQIUABQAAAAIAAAAITyI4qsINQEAAKAPAABEAAAAAAAAAAAAAAAAAAEBAABhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhLm00YVBLAQIUABQAAAAIAAAAITy6LTFkEQAAALgLAABEAAAAAAAAAAAAAAAAAJgCAABiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiLm00YVBLBQYAAAAAAwADAB8BAAALAwAAAAA="
    }
}
