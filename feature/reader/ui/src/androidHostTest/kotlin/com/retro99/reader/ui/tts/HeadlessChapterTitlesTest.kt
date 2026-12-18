package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

/** The name a chapter prepared while charging gets: from its file's Contents entries. */
class HeadlessChapterTitlesTest {
    @Test
    fun `a chapter file is named by its Contents entries, a range where there are several`() {
        val titles = chapterTitlesByHref(
            listOf(
                "text/part2.xhtml#ch26" to "Chapter XXVI",
                "text/part2.xhtml#ch27" to "Chapter XXVII",
                "text/part3.xhtml" to "Chapter XXIX",
                "text/../text/part4.xhtml?x=1" to "Chapter XXX",
            ),
            range = { first, last -> "$first – $last" },
            more = { first, count -> "$first and $count more" },
        )

        assertEquals(
            mapOf(
                "text/part2.xhtml" to "Chapter XXVI – Chapter XXVII",
                "text/part3.xhtml" to "Chapter XXIX",
                "text/part4.xhtml" to "Chapter XXX",
            ),
            titles,
        )
    }
}
