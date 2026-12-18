package com.retro99.books.data

import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

// Shared by the Android host tests and the iPhone tests (build.gradle.kts adds this folder to both).
class ContentHashFileTest {

    // Known vectors (shasum -a 256): the content hash is a synced book's identity, so it must never move.
    @Test
    fun `the starter library books keep their content hash and size`() {
        val expected = mapOf(
            "frankenstein.epub" to ("0b5c070e2cde4d8bb36ef707f9d024465b00d0c49c078f0a148270f55b8c8780" to 685_797L),
            "pride-and-prejudice.epub" to ("85814417c1a74d2ca7f3b077b47454d0cfc728392d40d846d1c97d44f24c5279" to 831_959L),
            "the-adventures-of-sherlock-holmes.epub" to ("644ab66744e64b03915d0d1ee6167c1de1b7a17f0544c81fc31ad4ad3585d59c" to 742_083L),
        )
        expected.forEach { (name, vector) ->
            val path = "$STARTER_LIBRARY_DIR/$name"
            assertEquals(vector.first, calculateFileContentHash(path), name)
            assertEquals(vector.second, fileSizeBytes(path), name)
        }
    }

    @Test
    fun `a large file keeps its content hash`() = assertLargeFileContentHash()

    @Test
    fun `overlapping large file fixtures clean up independently`() {
        assertLargeFileContentHash { assertLargeFileContentHash() }
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun assertLargeFileContentHash(beforeSizeCheck: () -> Unit = {}) {
        // Given: 64 MB and 123 bytes of i % 251, so it ends mid-chunk
        val size = 64L * 1024 * 1024 + 123
        val path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "content-hash-large-${Uuid.random()}.bin"
        val pattern = ByteArray(251 * 1024) { index -> (index % 251).toByte() }
        FileSystem.SYSTEM.sink(path).buffer().use { sink ->
            var left = size
            while (left > 0) {
                val count = minOf(left, pattern.size.toLong()).toInt()
                sink.write(pattern, 0, count)
                left -= count
            }
        }
        try {
            // Then
            assertEquals("2553036b2db35649e69e2c77b8e8a7f19048cc369c7dd243e1db393b57bdc990", calculateFileContentHash(path.toString()))
            beforeSizeCheck()
            assertEquals(size, fileSizeBytes(path.toString()))
        } finally {
            FileSystem.SYSTEM.delete(path)
        }
    }

    @Test
    fun `a missing file has size 0`() {
        assertEquals(0L, fileSizeBytes("/no/such/parrot/file".toPath().toString()))
    }
}
