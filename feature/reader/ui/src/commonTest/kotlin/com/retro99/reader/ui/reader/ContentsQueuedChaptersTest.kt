package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationState
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The Contents list's queued chapters (`prep-chaptersQueue`): "Queued · next / 2nd / 3rd".
 *
 * The card at the top of that board, with "Prepare next 3", is **not** built in this run:
 * it picks chapters the reader has not opened, which needs the headless extractor, and the
 * parity gate did not pass. Marking a chapter the user queued themselves needs none of
 * that, so it is here.
 */
class ContentsQueuedChaptersTest {

    private val hrefs = listOf("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml", "c5.xhtml")

    private fun statuses(
        readyHrefs: Set<String> = emptySet(),
        preparation: TtsChapterPreparationState = TtsChapterPreparationState.Idle,
        queuedHrefs: List<String> = emptyList(),
    ) = contentsChapterStatuses(
        hrefs = hrefs,
        readyHrefs = readyHrefs,
        preparation = preparation,
        queuedHrefs = queuedHrefs,
    )

    @Test fun `a queued chapter says where it is in the queue - counting from next`() {
        assertEquals(
            mapOf(
                "c3.xhtml" to PreparedChapterStatus.Queued(1),
                "c4.xhtml" to PreparedChapterStatus.Queued(2),
                "c5.xhtml" to PreparedChapterStatus.Queued(3),
            ),
            statuses(queuedHrefs = listOf("c3.xhtml", "c4.xhtml", "c5.xhtml")),
        )
    }

    @Test fun `the one preparing now beats being queued - because it is no longer waiting`() {
        assertEquals(
            mapOf(
                "c2.xhtml" to PreparedChapterStatus.Preparing(42),
                "c3.xhtml" to PreparedChapterStatus.Queued(1),
            ),
            statuses(
                preparation = TtsChapterPreparationState.Running("c2.xhtml", done = 42, total = 100),
                queuedHrefs = listOf("c2.xhtml", "c3.xhtml"),
            ),
        )
    }

    @Test fun `a ready chapter that is queued again says it is queued - which is the newer fact`() {
        assertEquals(
            mapOf("c1.xhtml" to PreparedChapterStatus.Queued(1)),
            statuses(readyHrefs = setOf("c1.xhtml"), queuedHrefs = listOf("c1.xhtml")),
        )
    }

    @Test fun `two contents entries into one file share one queued status`() {
        assertEquals(
            mapOf(
                "c3.xhtml" to PreparedChapterStatus.Queued(1),
                "c3.xhtml#part-2" to PreparedChapterStatus.Queued(1),
            ),
            contentsChapterStatuses(
                hrefs = listOf("c3.xhtml", "c3.xhtml#part-2"),
                readyHrefs = emptySet(),
                preparation = TtsChapterPreparationState.Idle,
                queuedHrefs = listOf("c3.xhtml"),
            ),
        )
    }

    @Test fun `nothing queued leaves the list exactly as it was`() {
        assertEquals(
            mapOf("c1.xhtml" to PreparedChapterStatus.Ready()),
            statuses(readyHrefs = setOf("c1.xhtml")),
        )
    }

    @Test fun `a chapter queued but not in the contents says nothing about any row`() {
        assertEquals(emptyMap(), statuses(queuedHrefs = listOf("elsewhere.xhtml")))
    }

    @Test fun `the legend still explains only the headphones icon`() {
        // A queued chapter has no audio yet, so there is no icon to explain.
        assertEquals(
            false,
            contentsShowsAudioLegend(statuses(queuedHrefs = listOf("c3.xhtml"))),
        )
        assertEquals(
            true,
            contentsShowsAudioLegend(statuses(readyHrefs = setOf("c1.xhtml"))),
        )
    }

    // A Gutenberg-style book: every contents entry is "file#id", several per file.
    private val gutenberg = listOf("f5.html#a1", "f6.html#a2", "f6.html#a3", "f7.html#a4")

    @Test fun `preparing shows under the first fragment entry of its file - RA-43`() {
        assertEquals(
            mapOf(
                "f6.html#a2" to PreparedChapterStatus.Preparing(10),
                "f7.html#a4" to PreparedChapterStatus.Queued(1),
            ),
            contentsChapterStatuses(
                hrefs = gutenberg,
                readyHrefs = emptySet(),
                preparation = TtsChapterPreparationState.Running("f6.html", done = 10, total = 100),
                queuedHrefs = listOf("f6.html", "f7.html"),
            ),
        )
    }
}
