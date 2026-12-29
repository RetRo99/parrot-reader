package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Turning what the reader screen knows into what the chooser needs.
 *
 * The reading order is the book's own; "ready" comes from the prepared store's manifests,
 * "queued" from the queue table, and "unreadable" from each chapter's own bytes. All four
 * arrive keyed in their own shapes, and a chapter has to be recognised across them: the
 * prepared store and the queue both key by the comparison form of the href, and so does
 * this.
 */
class PrepareAheadCandidatesTest {

    @Test fun `the live offer needs the immediate next resource in reading order`() {
        val order = listOf("first.xhtml", "second.xhtml", "third.xhtml")
        assertEquals("second.xhtml", chapterAfter(order, "first.xhtml#heading"))
        assertNull(chapterAfter(order, "third.xhtml"))
        assertNull(chapterAfter(order, "unknown.xhtml"))
    }

    @Test fun `the live offer is for an unprepared or partially prepared chapter`() {
        assertTrue(null.canOfferPreparation())
        assertTrue(PreparedChapterStatus.PartlyReady(40).canOfferPreparation())
        assertFalse(PreparedChapterStatus.Ready().canOfferPreparation())
        assertFalse(PreparedChapterStatus.Ready(anotherVoice = true).canOfferPreparation())
        assertFalse(PreparedChapterStatus.Queued(1).canOfferPreparation())
        assertFalse(PreparedChapterStatus.Preparing(40).canOfferPreparation())
    }

    @Test fun `a chapter in none of the sets is a plain candidate`() {
        assertEquals(
            listOf(
                PrepareNextCandidate("c1.xhtml"),
                PrepareNextCandidate("c2.xhtml"),
            ),
            prepareAheadCandidates(
                readingOrder = listOf("c1.xhtml", "c2.xhtml"),
                readyHrefs = emptySet(),
                queuedHrefs = emptySet(),
                unreadableHrefs = emptySet(),
            ),
        )
    }

    @Test fun `ready - queued and unreadable each reach the chapter they belong to`() {
        assertEquals(
            listOf(
                PrepareNextCandidate("c1.xhtml", isReady = true),
                PrepareNextCandidate("c2.xhtml", isQueued = true),
                PrepareNextCandidate("c3.xhtml", canBePrepared = false),
                PrepareNextCandidate("c4.xhtml"),
            ),
            prepareAheadCandidates(
                readingOrder = listOf("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml"),
                readyHrefs = setOf("c1.xhtml"),
                queuedHrefs = setOf("c2.xhtml"),
                unreadableHrefs = setOf("c3.xhtml"),
            ),
        )
    }

    @Test fun `jobs in another book do not use slots for chapters with the same filenames`() {
        val readingOrder = (1..7).map { "c$it.xhtml" }
        val state = ReaderViewState(
            bookType = BookType.EBOOK,
            bookUuid = "this-book",
            chapterAudioQueue = (2..4).map { index ->
                ChapterAudioQueueEntry(
                    jobId = "job-$index",
                    chapterHref = "c$index.xhtml",
                    chapterTitle = null,
                    bookTitle = "Another book",
                    startSentenceIndex = 0,
                    isRunning = false,
                    bookId = "other-book",
                )
            },
        )
        val candidates = prepareAheadCandidates(readingOrder, emptySet(), state.prepareAheadQueuedHrefs(), emptySet())
        assertEquals(listOf("c2.xhtml", "c3.xhtml", "c4.xhtml"), chooseNextChaptersToPrepare(candidates, "c1.xhtml"))
        val withLocalJob = state.copy(chapterAudioQueue = state.chapterAudioQueue +
            state.chapterAudioQueue.first().copy(jobId = "local", bookId = "this-book"))
        assertEquals(setOf("c2.xhtml"), withLocalJob.prepareAheadQueuedHrefs())
    }

    @Test fun `a chapter is recognised whatever form the href arrives in`() {
        // The contents entry carries a fragment, the queue carries the file, and the
        // reading order may carry a leading slash. One chapter, one candidate.
        assertEquals(
            listOf(PrepareNextCandidate("c1.xhtml", isReady = true, isQueued = true)),
            prepareAheadCandidates(
                readingOrder = listOf("c1.xhtml"),
                readyHrefs = setOf("c1.xhtml#start"),
                queuedHrefs = setOf("c1.xhtml"),
                unreadableHrefs = emptySet(),
            ),
        )
    }

    @Test fun `the reading order keeps its order and its own spelling of each href`() {
        // The href handed back is the one the queue will be asked for, so it stays as the
        // reading order spelled it rather than as some set spelled it.
        val candidates = prepareAheadCandidates(
            readingOrder = listOf("text/c2.xhtml", "text/c1.xhtml"),
            readyHrefs = emptySet(),
            queuedHrefs = emptySet(),
            unreadableHrefs = emptySet(),
        )
        assertEquals(listOf("text/c2.xhtml", "text/c1.xhtml"), candidates.map { it.href })
    }

    @Test fun `an empty reading order makes no candidates`() {
        assertEquals(
            emptyList(),
            prepareAheadCandidates(
                readingOrder = emptyList(),
                readyHrefs = setOf("c1.xhtml"),
                queuedHrefs = emptySet(),
                unreadableHrefs = emptySet(),
            ),
        )
    }

    @Test fun `the whole rule - end to end - gives the card its three chapters`() {
        // What the Contents card really asks: the reading order and the three sets in,
        // three hrefs out.
        val candidates = prepareAheadCandidates(
            readingOrder = listOf("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml", "c5.xhtml", "c6.xhtml"),
            readyHrefs = setOf("c2.xhtml"),
            queuedHrefs = setOf("c3.xhtml"),
            unreadableHrefs = setOf("c4.xhtml"),
        )
        assertEquals(
            listOf("c5.xhtml", "c6.xhtml"),
            chooseNextChaptersToPrepare(candidates, currentHref = "c1.xhtml"),
        )
    }

    @Test fun `ready statuses keyed by fragment entries mark the spine files as ready`() {
        assertEquals(
            listOf(
                PrepareNextCandidate("f5.html"),
                PrepareNextCandidate("f6.html", isReady = true),
            ),
            prepareAheadCandidates(
                readingOrder = listOf("f5.html", "f6.html"),
                readyHrefs = setOf("f6.html#a2", "f6.html#a3"),
                queuedHrefs = emptySet(),
                unreadableHrefs = emptySet(),
            ),
        )
    }
}
