package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

/** Vectors made with an independent implementation of Dropbox's documented algorithm (SHA-256 of the SHA-256s of 4 MiB blocks). */
class DropboxContentHashTest {
    private fun pattern(size: Int) = ByteArray(size) { ((it * 7) % 251).toByte() }

    @Test fun `an empty file`() = assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", dropboxContentHash(ByteArray(0)))

    @Test fun `one short block is hashed twice`() = assertEquals("4f8b42c22dd3729b519ba6f68d2da7cc5b2d606d05daed5ad5128cc03e6c6358", dropboxContentHash("abc".encodeToByteArray()))

    @Test fun `exactly one block`() = assertEquals("fa03b9654affc7723a5e28412eb760da1104a195e3c64e566e333da692a5872e", dropboxContentHash(pattern(4 * 1024 * 1024)))

    @Test fun `a file just over one block is two blocks`() = assertEquals("4352ea00f8255505c04504c6ef0a1727cef2aabc36d90f4bc7dd723c5544b4b6", dropboxContentHash(pattern(4 * 1024 * 1024 + 10)))

    @Test fun `hashes of a file are those of its bytes`() {
        val dir = createTestDirectory("hashes-of-file")
        try {
            for (size in listOf(0, 5, 4 * 1024 * 1024, 4 * 1024 * 1024 + 10)) {
                val bytes = pattern(size)
                val file = dir / "f$size"
                file.writeBytes(bytes)
                assertEquals(okio.ByteString.of(*bytes).sha256().hex() to dropboxContentHash(bytes), hashesOfFile(file), "size $size")
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
