package com.retro99.epub.implementation.narration

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OverlayWriterTest {

    @Test
    fun `smil carries fragments and clock values in seconds`() {
        val smil = smilFor("../text/c1.xhtml", listOf(OverlayClip("pa-1", "../audio/01.mp3", 12_345, 15_100)))
        assertTrue("""<text src="../text/c1.xhtml#pa-1"/>""" in smil)
        assertTrue("""clipBegin="12.345s" clipEnd="15.100s"""" in smil)
        assertTrue("""epub:textref="../text/c1.xhtml"""" in smil)
    }

    @Test
    fun `media duration is hours minutes seconds and millis`() {
        assertEquals("1:02:03.045", mediaDuration(3_723_045))
        assertEquals("0:00:00.000", mediaDuration(0))
    }

    private val opf = """<package version="3.0"><metadata><dc:title>T</dc:title></metadata>
<manifest>
<item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/>
<item id="c2" media-type="application/xhtml+xml" href="c2.xhtml" media-overlay="old"/>
<item id="c3" href="c3.xhtml" media-type="application/xhtml+xml"/>
</manifest><spine><itemref idref="c1"/></spine></package>"""

    @Test
    fun `package gets overlays items and durations and keeps the rest`() {
        val result = rewritePackage(
            opf,
            overlays = mapOf("c1" to "s1", "c2" to "s2"),
            smils = listOf(SmilItem("s1", "smil/a.smil", 4_000), SmilItem("s2", "smil/b.smil", 1_500)),
            audio = listOf(AudioItem("a1", "audio/01.mp3", "audio/mpeg")),
            totalDurationMs = 90_000,
        )
        assertTrue("""<item id="c1" href="c1.xhtml" media-type="application/xhtml+xml" media-overlay="s1"/>""" in result)
        assertTrue("""media-overlay="s2"/>""" in result && "old" !in result)
        assertTrue("""<item id="c3" href="c3.xhtml" media-type="application/xhtml+xml"/>""" in result)
        assertTrue("""<item id="s1" href="smil/a.smil" media-type="application/smil+xml"/>""" in result)
        assertTrue("""<item id="a1" href="audio/01.mp3" media-type="audio/mpeg"/>""" in result)
        assertTrue("""<meta property="media:duration">0:01:30.000</meta>""" in result)
        assertTrue("""<meta property="media:duration" refines="#s2">0:00:01.500</meta>""" in result)
        assertTrue("""<meta property="media:active-class">-epub-media-overlay-active</meta>""" in result)
        assertTrue("<dc:title>T</dc:title>" in result && "<spine>" in result)
    }

    private fun withTitle(opf: String, title: String?) = rewritePackage(opf, emptyMap(), emptyList(), emptyList(), 1_000, title)

    @Test
    fun `a new title replaces only the first dc title text and keeps its attributes`() {
        val two = opf.replace("<dc:title>T</dc:title>", """<dc:title id="t1">T</dc:title><dc:title id="t2">Sub</dc:title>""")
        val result = withTitle(two, "T (narrated)")
        assertTrue("""<dc:title id="t1">T (narrated)</dc:title>""" in result, result)
        assertTrue("""<dc:title id="t2">Sub</dc:title>""" in result, result)
    }

    @Test
    fun `a new title is escaped for xml`() {
        assertTrue("<dc:title>Tom &amp; Jerry &lt;1&gt; (narrated)</dc:title>" in withTitle(opf, "Tom & Jerry <1> (narrated)"))
    }

    @Test
    fun `no title given leaves the dc title as it was and a package without one gets one`() {
        assertTrue("<dc:title>T</dc:title>" in withTitle(opf, null))
        val none = opf.replace("<dc:title>T</dc:title>", "")
        assertTrue("<dc:title>X (narrated)</dc:title>" in withTitle(none, "X (narrated)"))
    }
}
