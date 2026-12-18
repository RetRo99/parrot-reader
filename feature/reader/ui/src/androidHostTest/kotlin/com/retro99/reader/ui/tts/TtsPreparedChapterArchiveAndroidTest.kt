package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The shared archive against what only Android has: its prepared store and java.util.zip. */
class TtsPreparedChapterArchiveAndroidTest {
    private val root = Files.createTempDirectory("prepared-archive-android").toFile()
    private val store = TtsPreparedStore(File(root, "store"), { 1_000_000L })
    private val archive = TtsPreparedChapterArchive()
    private val id = PreparedChapterId("book-1", "local", "chapter-1.xhtml")
    private val settings = PreparedVoiceSettings("system", null, 1f, 1f)
    private val keys = TtsAudioCacheStore(root.toOkioPath()).let { cache ->
        listOf("One sentence.", "Another sentence.").map { cache.key("system", null, 1f, 1f, it) }
    }

    @AfterTest fun cleanup() { root.deleteRecursively() }

    private fun packed(): PreparedArchiveResult.Packed {
        store.begin(id, settings, keys)
        store.add(id, keys[0], File(root, "a.m4a").apply { writeBytes(ByteArray(1_200) { 1 }) }, 1_500)
        store.add(id, keys[1], File(root, "b.m4a").apply { writeBytes(ByteArray(1_800) { 2 }) }, 2_000)
        store.markComplete(id)
        return assertIs<PreparedArchiveResult.Packed>(
            archive.pack(store.chapterFolder(id).toOkioPath(), File(root, "chapter.zip").toOkioPath()),
        )
    }

    @Test fun `an unpacked chapter is read back by the store it was installed into`() {
        val result = packed()
        val second = TtsPreparedStore(File(root, "store-2"), { 2_000_000L })
        val target = second.chapterFolder(id)
        assertIs<PreparedArchiveResult.Installed>(archive.unpack(result.file, id, target.toOkioPath()))
        assertEquals(PreparedChapterState.Ready(3_000), second.state(id, settings))
        val audio = second.lookup(id, keys[0])
        assertEquals(1_500L, audio?.durationMs)
        assertEquals(1_200L, audio?.file?.length())
    }

    @Test fun `the shared writer gives the bytes ZipOutputStream gave, so backups keep their hash`() {
        val result = packed()
        val folder = store.chapterFolder(id)
        // How Android packed a chapter before the archive moved to common code.
        val expected = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { stream ->
                stream.setMethod(ZipOutputStream.STORED)
                listOf("manifest.json", "${keys[0]}.m4a", "${keys[1]}.m4a").forEach { name ->
                    val data = ZipFile(result.file.toFile()).use { it.getInputStream(it.getEntry(name)).readBytes() }
                    if (name != "manifest.json") assertContentEquals(File(folder, name).readBytes(), data)
                    stream.putNextEntry(
                        ZipEntry(name).apply {
                            method = ZipEntry.STORED
                            time = PACKED_ENTRY_TIME
                            size = data.size.toLong()
                            compressedSize = data.size.toLong()
                            crc = CRC32().apply { update(data) }.value
                        },
                    )
                    stream.write(data)
                    stream.closeEntry()
                }
            }
        }.toByteArray()
        assertContentEquals(expected, result.file.toFile().readBytes())
        ZipFile(result.file.toFile()).use { zip ->
            zip.entries().toList().forEach { entry -> assertEquals(PACKED_ENTRY_TIME, entry.time, entry.name) }
        }
    }
}
