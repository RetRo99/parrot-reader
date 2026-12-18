package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Which chapters "Prepare next 3" queues.
 *
 * The design: "queues the 3 spine chapters after the current one that aren't ready with
 * the current settings; hidden when none are left or the book uses recorded narration".
 * So the choice is made over the **reading order**, not over the table of contents —
 * several contents entries can share one XHTML file, and it is the file that gets prepared
 * (plan decision 8).
 *
 * "Hidden" is this function returning nothing: the card draws itself only when there is
 * something for the button to do.
 */
class PrepareNextChaptersTest {

    @Test fun `the three chapters after the current one`() {
        assertEquals(
            listOf("c2.xhtml", "c3.xhtml", "c4.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = candidates("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml", "c5.xhtml"),
                currentHref = "c1.xhtml",
            ),
        )
    }

    @Test fun `the current chapter is never one of them`() {
        // It is the one being read. The row in the Listening sheet is what prepares it.
        val chosen = chooseNextChaptersToPrepare(
            readingOrder = candidates("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml"),
            currentHref = "c2.xhtml",
        )
        assertEquals(listOf("c3.xhtml", "c4.xhtml"), chosen)
        assertTrue("c2.xhtml" !in chosen)
    }

    @Test fun `fewer than three left means fewer than three - not three from elsewhere`() {
        // It never wraps round to the beginning of the book: "the next chapters", as the
        // card says, are ahead of you.
        assertEquals(
            listOf("c4.xhtml", "c5.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = candidates("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml", "c5.xhtml"),
                currentHref = "c3.xhtml",
            ),
        )
        assertEquals(
            listOf("c5.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = candidates("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml", "c5.xhtml"),
                currentHref = "c4.xhtml",
            ),
        )
    }

    @Test fun `the last chapter of the book leaves nothing - so the card is hidden`() {
        assertEquals(
            emptyList(),
            chooseNextChaptersToPrepare(
                readingOrder = candidates("c1.xhtml", "c2.xhtml"),
                currentHref = "c2.xhtml",
            ),
        )
    }

    @Test fun `a chapter already ready with these settings is passed over`() {
        // "that aren't ready with the current settings". The chooser looks further on
        // rather than offering three slots and spending one of them on nothing.
        assertEquals(
            listOf("c3.xhtml", "c5.xhtml", "c6.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = listOf(
                    candidate("c1.xhtml"),
                    candidate("c2.xhtml", isReady = true),
                    candidate("c3.xhtml"),
                    candidate("c4.xhtml", isReady = true),
                    candidate("c5.xhtml"),
                    candidate("c6.xhtml"),
                ),
                currentHref = "c1.xhtml",
            ),
        )
    }

    @Test fun `existing requests in the group are not queued again`() {
        // Chapters two and four occupy two of the three positions even though they need no new request.
        assertEquals(
            listOf("c3.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = listOf(
                    candidate("c1.xhtml"),
                    candidate("c2.xhtml", isQueued = true),
                    candidate("c3.xhtml"),
                    candidate("c4.xhtml", isQueued = true),
                    candidate("c5.xhtml"),
                ),
                currentHref = "c1.xhtml",
            ),
        )
    }

    @Test fun `three upcoming jobs already satisfy Prepare next 3`() {
        assertEquals(
            emptyList(),
            chooseNextChaptersToPrepare(
                readingOrder = listOf(
                    candidate("c1.xhtml"),
                    candidate("c2.xhtml", isQueued = true),
                    candidate("c3.xhtml", isQueued = true),
                    candidate("c4.xhtml", isQueued = true),
                    candidate("c5.xhtml"),
                    candidate("c6.xhtml"),
                    candidate("c7.xhtml"),
                ),
                currentHref = "c1.xhtml",
            ),
        )
    }

    @Test fun `an upcoming job occupies one place in the group`() {
        assertEquals(
            listOf("c3.xhtml", "c4.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = listOf(
                    candidate("c1.xhtml"),
                    candidate("c2.xhtml", isQueued = true),
                    candidate("c3.xhtml"),
                    candidate("c4.xhtml"),
                    candidate("c5.xhtml"),
                ),
                currentHref = "c1.xhtml",
            ),
        )
    }

    @Test fun `everything ahead already ready or queued leaves nothing - so the card is hidden`() {
        assertEquals(
            emptyList(),
            chooseNextChaptersToPrepare(
                readingOrder = listOf(
                    candidate("c1.xhtml"),
                    candidate("c2.xhtml", isReady = true),
                    candidate("c3.xhtml", isQueued = true),
                ),
                currentHref = "c1.xhtml",
            ),
        )
    }

    @Test fun `a book with recorded narration offers nothing`() {
        // It has its own audio. Nothing needs preparing, so the card is hidden whatever
        // the chapters say.
        assertEquals(
            emptyList(),
            chooseNextChaptersToPrepare(
                readingOrder = candidates("r1.xhtml", "r2.xhtml", "r3.xhtml", "r4.xhtml"),
                currentHref = "r1.xhtml",
                usesRecordedNarration = true,
            ),
        )
    }

    @Test fun `a chapter the reader cannot read is passed over - and the next one taken`() {
        // The parity gate's remaining refusal: a document that is not well-formed XML.
        // The queue would drop it with a reason, so spending one of the three on it would
        // quietly give the user two chapters when they asked for three.
        assertEquals(
            listOf("c2.xhtml", "c4.xhtml", "c5.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = listOf(
                    candidate("c1.xhtml"),
                    candidate("c2.xhtml"),
                    candidate("c3.xhtml", canBePrepared = false),
                    candidate("c4.xhtml"),
                    candidate("c5.xhtml"),
                ),
                currentHref = "c1.xhtml",
            ),
        )
    }

    @Test fun `only malformed chapters ahead leaves nothing - so the card is hidden`() {
        assertEquals(
            emptyList(),
            chooseNextChaptersToPrepare(
                readingOrder = listOf(
                    candidate("c1.xhtml"),
                    candidate("c2.xhtml", canBePrepared = false),
                    candidate("c3.xhtml", canBePrepared = false),
                ),
                currentHref = "c1.xhtml",
            ),
        )
    }

    @Test fun `the current chapter is found by its file - fragment and all`() {
        // A contents entry carries "c2.xhtml#part3"; the reading order carries the file.
        // The file is what gets prepared, so they have to meet in the comparison form.
        assertEquals(
            listOf("c3.xhtml", "c4.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = candidates("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml"),
                currentHref = "c2.xhtml#part3",
            ),
        )
    }

    @Test fun `with no current chapter the choice starts at the beginning of the book`() {
        // Contents can be opened before the reader has settled on a resource.
        assertEquals(
            listOf("c1.xhtml", "c2.xhtml", "c3.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = candidates("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml"),
                currentHref = null,
            ),
        )
    }

    @Test fun `a current chapter that is not in the reading order starts at the beginning`() {
        assertEquals(
            listOf("c1.xhtml", "c2.xhtml"),
            chooseNextChaptersToPrepare(
                readingOrder = candidates("c1.xhtml", "c2.xhtml"),
                currentHref = "nowhere.xhtml",
            ),
        )
    }

    @Test fun `an empty book offers nothing`() {
        assertEquals(
            emptyList(),
            chooseNextChaptersToPrepare(readingOrder = emptyList(), currentHref = null),
        )
    }

    @Test fun `the count the card's button names is the count it queues`() {
        // The button says "Prepare next 3" and the design's number is three. If these
        // ever disagree the button lies about what pressing it does.
        assertEquals(3, PREPARE_NEXT_CHAPTER_COUNT)
        assertEquals(
            PREPARE_NEXT_CHAPTER_COUNT,
            chooseNextChaptersToPrepare(
                readingOrder = candidates("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml", "c5.xhtml"),
                currentHref = "c1.xhtml",
            ).size,
        )
    }

    private fun candidate(
        href: String,
        isReady: Boolean = false,
        isQueued: Boolean = false,
        canBePrepared: Boolean = true,
    ) = PrepareNextCandidate(
        href = href,
        isReady = isReady,
        isQueued = isQueued,
        canBePrepared = canBePrepared,
    )

    private fun candidates(vararg hrefs: String) = hrefs.map { href -> candidate(href) }
}
