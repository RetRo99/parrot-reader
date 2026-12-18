@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.books.data

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Stands in for web/app/.../book-import.mjs: packedSize and readPacked over a 70000-byte pattern file
// (byte i = (i * 31 + 7) and 0xFF), the same file the other platforms hash. Expected value from
// scripts/kosync-test/kosync_ref.py, NOT from a running KOReader.
private fun installFakeBooks() {
    js(
        """(() => {
            const bytes = new Int8Array(70000).map((_, i) => (i * 31 + 7) & 0xFF);
            // Added to what the page has (karma.config.d/parrot-inflate.js), not replacing it: other tests need those.
            globalThis.parrotBooks = Object.assign(globalThis.parrotBooks || {}, {
                packedSize: (path) => Promise.resolve(path === "/book.epub" ? bytes.length : -1),
                readPacked: (path, offset, length) => Promise.resolve(bytes.slice(offset, offset + length)),
            });
        })()""",
    )
}

class KosyncDocumentIdWebTest {

    @Test
    fun `a packed book on web hashes as the reference does`() = runTest {
        installFakeBooks()
        val reader = openFileBytes("/book.epub") ?: error("no reader")
        assertEquals("7c495b34b24f561520622156e96f834d", KosyncDocumentId.compute(reader))
        assertEquals(0, reader.read(70000, 1024).size)
    }

    @Test
    fun `a path that stands for no book has no reader on web`() = runTest {
        installFakeBooks()
        assertNull(openFileBytes("/nothing.epub"))
    }
}
