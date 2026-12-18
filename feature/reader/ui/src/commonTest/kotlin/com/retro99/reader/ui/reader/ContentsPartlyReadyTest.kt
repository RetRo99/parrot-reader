package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The designer's answer 10: a partly prepared chapter says "Audio partly ready · <pct>%" in
 * Contents, with no icon; the headphones keep meaning fully ready.
 */
class ContentsPartlyReadyTest {

    private val hrefs = listOf("c1.xhtml", "c2.xhtml#a", "c2.xhtml#b", "c3.xhtml", "c4.xhtml")

    @Test fun `a partly prepared file is partly ready for each of its entries`() {
        val statuses = contentsChapterStatuses(
            hrefs = hrefs,
            readyHrefs = setOf("c1.xhtml"),
            preparation = TtsChapterPreparationState.Idle,
            partlyReadyPercents = mapOf("c2.xhtml" to 40),
        )

        assertEquals(PreparedChapterStatus.Ready(), statuses["c1.xhtml"])
        assertEquals(PreparedChapterStatus.PartlyReady(40), statuses["c2.xhtml#a"])
        assertEquals(PreparedChapterStatus.PartlyReady(40), statuses["c2.xhtml#b"])
        assertEquals(null, statuses["c3.xhtml"])
    }

    @Test fun `preparing and queued are newer than what is on disk`() {
        val statuses = contentsChapterStatuses(
            hrefs = hrefs,
            readyHrefs = emptySet(),
            preparation = TtsChapterPreparationState.Running(chapterHref = "c3.xhtml", done = 10, total = 20),
            queuedHrefs = listOf("c4.xhtml"),
            partlyReadyPercents = mapOf("c3.xhtml" to 30, "c4.xhtml" to 10),
        )

        assertEquals(PreparedChapterStatus.Preparing(50), statuses["c3.xhtml"])
        assertEquals(PreparedChapterStatus.Queued(1), statuses["c4.xhtml"])
    }

    @Test fun `partly ready alone does not show the legend - which explains the icon`() {
        assertFalse(contentsShowsAudioLegend(mapOf("c2.xhtml" to PreparedChapterStatus.PartlyReady(40))))
    }
}
