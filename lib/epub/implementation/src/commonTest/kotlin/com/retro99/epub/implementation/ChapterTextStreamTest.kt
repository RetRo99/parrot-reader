package com.retro99.epub.implementation

import com.github.michaelbull.result.getError
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.epub.implementation.check.ByteArraySource
import com.retro99.epub.implementation.check.TestEntry
import com.retro99.epub.implementation.check.TestEpub
import com.retro99.epub.implementation.check.TestZip
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** forEachChapterText hands chapters over one at a time, for counting a whole book's words. */
class ChapterTextStreamTest {

    private fun reader(entries: List<TestEntry>) = EpubTextReaderImpl(RecordingAnalytics()).apply {
        val bytes = TestZip.build(entries)
        openSource = { ByteArraySource(bytes) }
    }

    private suspend fun stream(entries: List<TestEntry>): Pair<List<Pair<String, String?>>, Any?> {
        val chapters = mutableListOf<Pair<String, String?>>()
        val result = reader(entries).forEachChapterText("book.epub") { href, text -> chapters += href to text }
        return chapters to result.getError()
    }

    @Test
    fun `each reading-order chapter is handed over with its text`() = runTest {
        val (chapters, error) = stream(TestEpub.entries())
        assertNull(error)
        assertEquals(listOf("OEBPS/chapter1.xhtml" to "The ferry left at dusk."), chapters.map { (href, text) -> href to text?.trim() })
    }

    @Test
    fun `a chapter missing from the archive is handed over without text`() = runTest {
        val (chapters, error) = stream(TestEpub.entries().filterNot { it.name == "OEBPS/chapter1.xhtml" })
        assertNull(error)
        assertEquals(listOf<Pair<String, String?>>("OEBPS/chapter1.xhtml" to null), chapters)
    }

    @Test
    fun `an epub whose encryption xml encrypts content gives an error and no chapters`() = runTest {
        val aes = TestEpub.encryption("http://www.w3.org/2001/04/xmlenc#aes256-cbc", "OEBPS/chapter1.xhtml")
        val (chapters, error) = stream(TestEpub.entries() + TestEntry("META-INF/encryption.xml", aes))
        assertNotNull(error)
        assertEquals(emptyList(), chapters)
    }

    @Test
    fun `obfuscated fonts alone still give the chapters`() = runTest {
        val fonts = TestEpub.encryption("http://www.idpf.org/2008/embedding", "OEBPS/fonts/serif.otf")
        val (chapters, error) = stream(TestEpub.entries() + TestEntry("META-INF/encryption.xml", fonts))
        assertNull(error)
        assertEquals(1, chapters.size)
    }
}
