package com.retro99.books.data

import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.buffer
import okio.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Shared by the Android host tests and the iPhone tests. The fixture hashes come from the Python model
// scripts/kosync-test/kosync_ref.py (KOReader's util.partialMD5 read from source), NOT from running KOReader.
class KosyncDocumentIdFileTest {

    @Test
    fun `the R1 fixture books hash as the reference model does`() = runTest {
        val expected = mapOf(
            "pd-pride-linear-no.epub" to "6726a6dcc1fac96ebfaf9f542b46a804",
            "pd-alice-epub2-ncx.epub" to "404998c3e79e2bd382f8471e51df03f9",
            "pd-short.pdf" to "9c8d6fe49b76f8639cba80fb884fa32a",
        )
        expected.forEach { (name, hash) ->
            val reader = openFileBytes("$KOSYNC_FIXTURES_DIR/$name") ?: error("missing fixture $name")
            assertEquals(hash, KosyncDocumentId.compute(reader), name)
        }
    }

    @Test
    fun `a file on disk hashes the same as the same bytes in memory`() = runTest {
        val path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "kosync-docid-70000.bin"
        FileSystem.SYSTEM.sink(path).buffer().use { it.write(ByteArray(70000) { i -> ((i * 31L + 7) and 0xFF).toByte() }) }
        try {
            val reader = openFileBytes(path.toString()) ?: error("no reader")
            assertEquals("7c495b34b24f561520622156e96f834d", KosyncDocumentId.compute(reader))
            assertEquals(0, reader.read(70000, 1024).size)
        } finally {
            FileSystem.SYSTEM.delete(path)
        }
    }

    @Test
    fun `a missing file has no reader`() = runTest {
        assertNull(openFileBytes("/no/such/parrot/file.epub"))
    }
}
