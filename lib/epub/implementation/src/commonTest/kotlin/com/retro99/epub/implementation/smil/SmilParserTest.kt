package com.retro99.epub.implementation.smil

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.epub.implementation.di.EpubModule
import kotlin.test.Test
import kotlin.test.assertEquals

class SmilParserTest {
    private val analytics = RecordingAnalytics()
    private val parser = SmilParser(EpubModule().provideXml(), SmilClockParser(analytics), analytics)

    @Test
    fun `a nested sequence before a direct body clip stays first`() {
        assertEquals(listOf("a.m4a", "b.m4a"), audioFiles("<seq>${clip("a")}</seq>${clip("b")}"))
    }

    @Test
    fun `direct and nested sequence clips retain their interleaved order`() {
        assertEquals(
            listOf("a.m4a", "b.m4a", "c.m4a", "d.m4a"),
            audioFiles("<seq>${clip("a")}<seq>${clip("b")}</seq>${clip("c")}<seq>${clip("d")}</seq></seq>"),
        )
    }

    private fun audioFiles(body: String): List<String> =
        parser.parseClips("""<smil xmlns="http://www.w3.org/ns/SMIL"><body>$body</body></smil>""").map { it.audioSrc }

    private fun clip(name: String) =
        """<par><text src="one.xhtml#$name"/><audio src="$name.m4a" clipBegin="0s" clipEnd="5s"/></par>"""
}
