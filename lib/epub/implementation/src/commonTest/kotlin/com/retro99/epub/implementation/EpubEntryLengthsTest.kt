package com.retro99.epub.implementation

import com.github.michaelbull.result.get
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.epub.implementation.check.ByteArraySource
import com.retro99.epub.implementation.check.TestEntry
import com.retro99.epub.implementation.check.TestZip
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0350: Readium counts one position per file in a fixed-layout book (EpubPositionsService.createFixed), not one per 1024 bytes. */
class EpubEntryLengthsTest {

    private fun lengths(layout: String?): List<Pair<String, Long>>? {
        val opf = """
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata>${layout?.let { "<meta property=\"rendition:layout\">$it</meta>" }.orEmpty()}</metadata>
              <manifest>
                <item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine><itemref idref="c1"/><itemref idref="c2"/></spine>
            </package>
        """.trimIndent()
        val bytes = TestZip.build(
            listOf(
                TestEntry("mimetype", "application/epub+zip"),
                TestEntry("META-INF/container.xml", """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>"""),
                TestEntry("OEBPS/content.opf", opf),
                TestEntry("OEBPS/c1.xhtml", "x".repeat(3000)),
                TestEntry("OEBPS/c2.xhtml", "y".repeat(100)),
            ),
        )
        val reader = EpubTextReaderImpl(RecordingAnalytics()).apply { openSource = { ByteArraySource(bytes) } }
        return kotlinx.coroutines.runBlocking { reader.readReadingOrderEntryLengths("/b.epub").get() }
    }

    @Test
    fun `a reflowable book reports each file's stored length`() = runTest {
        assertEquals(listOf("OEBPS/c1.xhtml" to 3000L, "OEBPS/c2.xhtml" to 100L), lengths(null))
    }

    @Test
    fun `a fixed layout book reports no length so every file is one position`() = runTest {
        assertEquals(listOf("OEBPS/c1.xhtml" to 0L, "OEBPS/c2.xhtml" to 0L), lengths("pre-paginated"))
    }
}
