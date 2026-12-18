package com.retro99.epub.implementation

import com.retro99.epub.implementation.check.ByteArraySource
import com.retro99.epub.implementation.check.TestEntry
import com.retro99.epub.implementation.check.TestZip
import com.retro99.epub.implementation.zip.RandomAccessSource
import com.retro99.epub.implementation.zip.ZipArchive
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** QA-BUG-2924, on every platform's inflater: the first bytes of a large entry are read without taking the rest of it from the archive. */
class ZipPrefixTest {
    private val data = ByteArray(300_000) { (it % 251).toByte() }
    private val limit = 100_000

    private class Counting(private val inner: RandomAccessSource) : RandomAccessSource by inner {
        var bytes = 0L
        override suspend fun readFully(position: Long, length: Int): ByteArray = inner.readFully(position, length).also { bytes += length }
    }

    private suspend fun prefixOf(entry: TestEntry): Pair<ByteArray?, Long> {
        val source = Counting(ByteArraySource(TestZip.build(listOf(entry))))
        return ZipArchive.open(source).use { archive ->
            val before = source.bytes
            archive.readPrefix(entry.name, limit) to source.bytes - before
        }
    }

    @Test
    fun `a stored entry gives its first bytes and reads no more`() = runTest {
        val (prefix, read) = prefixOf(TestEntry("c.xhtml", data))
        assertContentEquals(data.copyOf(limit), prefix)
        assertTrue(read <= limit + 30, "read $read bytes of a ${data.size} byte entry")
    }

    @Test
    fun `a deflated entry gives the start of its inflated bytes and reads no more than the limit`() = runTest {
        val (prefix, read) = prefixOf(TestEntry("c.xhtml", data, deflated = true))
        assertTrue(prefix != null && prefix.size in 99_000..limit, "the prefix is ${prefix?.size} bytes")
        assertContentEquals(data.copyOf(prefix!!.size), prefix)
        assertTrue(read <= limit + 30, "read $read bytes of a ${data.size} byte entry")
    }

    @Test
    fun `an entry shorter than the limit is given whole`() = runTest {
        val short = data.copyOf(5_000)
        assertContentEquals(short, prefixOf(TestEntry("a", short)).first)
        assertContentEquals(short, prefixOf(TestEntry("a", short, deflated = true)).first)
        assertEquals(null, ZipArchive.open(ByteArraySource(TestZip.build(listOf(TestEntry("a", short))))).use { it.readPrefix("missing", limit) })
    }
}
