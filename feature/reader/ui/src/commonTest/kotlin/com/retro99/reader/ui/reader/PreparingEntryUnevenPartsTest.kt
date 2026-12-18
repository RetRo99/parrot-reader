package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.navigator.preparationChapterTitle
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * RA-43/RA-44 round 2: two Contents entries in one file with uneven parts. The progress line
 * shows under the entry the run's title names (the notification and the queue card), not
 * under one picked by counting sentences.
 */
class PreparingEntryUnevenPartsTest {
    private val toc = listOf(
        TocItemUiModel(href = "c.xhtml", title = "Part one"),
        TocItemUiModel(href = "c.xhtml#p2", title = "Part two"),
    )

    // Part one is one long sentence; part two is nine short ones.
    private val texts = listOf("x".repeat(900)) + List(9) { "Short one." }

    @Test fun `the progress line names the entry the run's title names`() {
        val start = 1 // the first sentence of part two
        val title = preparationChapterTitle(toc, listOf("c.xhtml"), "c.xhtml", texts, start)
        assertEquals("Part two", title, "the notification's and the card's entry")

        val statuses = contentsChapterStatuses(
            hrefs = toc.map { item -> item.href },
            readyHrefs = emptySet(),
            preparation = TtsChapterPreparationState.Running(
                chapterHref = "c.xhtml",
                done = 0,
                total = texts.size,
                chapterTitle = title,
                startSentenceIndex = start,
            ),
            titles = toc.associate { item -> item.href to item.title },
        )

        assertEquals(mapOf("c.xhtml#p2" to PreparedChapterStatus.Preparing(0)), statuses)
    }
}
