package com.retro99.epub.implementation

import com.retro99.epub.implementation.check.ByteArraySource
import com.retro99.epub.implementation.check.TestEntry
import com.retro99.epub.implementation.check.TestZip
import com.retro99.epub.implementation.zip.ZipArchive
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fixed layout as Readium 3.4.0 reads it: EPUB 3 from rendition:layout, EPUB 2 from the display-options file. */
class EpubFixedLayoutTest {

    private fun opf(version: String, renditionLayout: String? = null) = """
        <package xmlns="http://www.idpf.org/2007/opf" version="$version">
          <metadata>${renditionLayout?.let { "<meta property=\"rendition:layout\">$it</meta>" }.orEmpty()}</metadata>
          <manifest><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest>
          <spine><itemref idref="c1"/></spine>
        </package>
    """.trimIndent()

    private fun displayOptions(fixed: String) = """
        <?xml version="1.0" encoding="UTF-8"?>
        <display_options>
          <platform name="*">
            <option name="fixed-layout">$fixed</option>
            <option name="open-to-spread">false</option>
          </platform>
        </display_options>
    """.trimIndent()

    private suspend fun fixedLayout(opf: String, vararg extra: TestEntry, unreadable: String? = null): Boolean {
        val built = TestZip.build(
            listOf(
                TestEntry("mimetype", "application/epub+zip"),
                TestEntry(
                    "META-INF/container.xml",
                    """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
                ),
                TestEntry("OEBPS/content.opf", opf),
                TestEntry("OEBPS/c1.xhtml", "<html><body><p>Page</p></body></html>"),
            ) + extra,
        )
        val bytes = unreadable?.let { name -> breakLocalHeader(built, name) } ?: built
        return ZipArchive.open(ByteArraySource(bytes)).use { archive -> EpubPackage.read(archive).fixedLayout }
    }

    @Test
    fun `an EPUB 2 with the iBooks display options file is fixed layout`() = runTest {
        assertEquals(true, fixedLayout(opf("2.0"), TestEntry("META-INF/com.apple.ibooks.display-options.xml", displayOptions("true"))))
    }

    @Test
    fun `an EPUB 2 with the Kobo display options file is fixed layout`() = runTest {
        assertEquals(true, fixedLayout(opf("2.0"), TestEntry("META-INF/com.kobobooks.display-options.xml", displayOptions("true"))))
    }

    @Test
    fun `an EPUB 2 whose display options say false is reflowable`() = runTest {
        assertEquals(false, fixedLayout(opf("2.0"), TestEntry("META-INF/com.apple.ibooks.display-options.xml", displayOptions("false"))))
    }

    @Test
    fun `an EPUB 2 with rendition layout only is reflowable as Readium reads it`() = runTest {
        assertEquals(false, fixedLayout(opf("2.0", renditionLayout = "pre-paginated")))
    }

    @Test
    fun `an EPUB 3 pre-paginated is fixed layout`() = runTest {
        assertEquals(true, fixedLayout(opf("3.0", renditionLayout = "pre-paginated")))
    }

    @Test
    fun `an EPUB 3 with only the iBooks display options file is reflowable`() = runTest {
        assertEquals(false, fixedLayout(opf("3.0"), TestEntry("META-INF/com.apple.ibooks.display-options.xml", displayOptions("true"))))
    }

    /** Spoils the local header signature of [name]'s entry: reading that entry then fails. */
    private fun breakLocalHeader(zip: ByteArray, name: String): ByteArray {
        val needle = name.encodeToByteArray()
        val at = (0..zip.size - needle.size).first { start -> needle.indices.all { zip[start + it] == needle[it] } }
        return zip.copyOf().also { it[at - 30] = 0 }
    }

    @Test
    fun `only the first platform block counts`() = runTest {
        val options = """
            <display_options>
              <platform name="*"><option name="open-to-spread">false</option></platform>
              <platform name="ipad"><option name="fixed-layout">true</option></platform>
            </display_options>
        """.trimIndent()
        assertEquals(false, fixedLayout(opf("2.0"), TestEntry("META-INF/com.apple.ibooks.display-options.xml", options)))
    }

    // Fix round 2.

    @Test
    fun `a byte order mark before the Apple file is skipped as Readium skips it`() = runTest {
        assertEquals(true, fixedLayout(opf("2.0"), TestEntry("META-INF/com.apple.ibooks.display-options.xml", "\uFEFF" + displayOptions("true"))))
    }

    @Test
    fun `a prefixed root leaves its platform child in no namespace`() = runTest {
        val options = """<ibooks:display_options xmlns:ibooks="http://x"><platform name="*"><option name="fixed-layout">true</option></platform></ibooks:display_options>"""
        assertEquals(true, fixedLayout(opf("2.0"), TestEntry("META-INF/com.apple.ibooks.display-options.xml", options)))
    }

    @Test
    fun `the option text is compared untrimmed`() = runTest {
        assertEquals(false, fixedLayout(opf("2.0"), TestEntry("META-INF/com.apple.ibooks.display-options.xml", displayOptions(" true\n"))))
    }

    @Test
    fun `an Apple file that is not XML falls back to the Kobo file`() = runTest {
        assertEquals(
            true,
            fixedLayout(
                opf("2.0"),
                TestEntry("META-INF/com.apple.ibooks.display-options.xml", "<display_options><platform name=\"*\">"),
                TestEntry("META-INF/com.kobobooks.display-options.xml", displayOptions("true")),
            ),
        )
    }

    @Test
    fun `a valid Apple file without the option does not fall back to Kobo`() = runTest {
        assertEquals(
            false,
            fixedLayout(
                opf("2.0"),
                TestEntry("META-INF/com.apple.ibooks.display-options.xml", "<display_options/>"),
                TestEntry("META-INF/com.kobobooks.display-options.xml", displayOptions("true")),
            ),
        )
    }

    @Test
    fun `an unreadable display options entry opens the package reflowable`() = runTest {
        val name = "META-INF/com.apple.ibooks.display-options.xml"
        assertEquals(false, fixedLayout(opf("2.0"), TestEntry(name, displayOptions("true")), unreadable = name))
    }
}
