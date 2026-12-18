package com.retro99.books.domain.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PairingTest {
    private val target = PairBook("e", "The Story of Pocahontas", listOf("Charles Dudley Warner"))

    @Test
    fun `the same title and author is likely and comes first`() {
        val ranked = rankPairCandidates(
            target,
            listOf(
                PairBook("a", "Alice in Wonderland", listOf("Lewis Carroll")),
                PairBook("b", "Story of Pocahontas, The", listOf("Warner, Charles Dudley")),
            ),
        )
        assertEquals(listOf("b", "a"), ranked.map { it.book.id })
        assertTrue(ranked[0].likely)
        assertFalse(ranked[1].likely)
    }

    @Test
    fun `the book itself is never offered`() {
        assertEquals(listOf("x"), rankPairCandidates(target, listOf(target, PairBook("x", "Other"))).map { it.book.id })
    }

    @Test
    fun `a subtitle and case do not matter and a title alone can match`() {
        val ranked = rankPairCandidates(target, listOf(PairBook("n", "THE STORY OF POCAHONTAS: a LibriVox recording")))
        assertTrue(ranked.single().likely)
    }

    @Test
    fun `the same title by another author scores below the same title and author`() {
        val ranked = rankPairCandidates(
            target,
            listOf(
                PairBook("w", "The Story of Pocahontas", listOf("Somebody Else")),
                PairBook("r", "The Story of Pocahontas", listOf("Charles Dudley Warner")),
            ),
        )
        assertEquals("r", ranked.first().book.id)
    }

    @Test
    fun `books that do not match are listed after the likely ones by title`() {
        val ranked = rankPairCandidates(
            target,
            listOf(PairBook("z", "Zebra"), PairBook("p", "Pocahontas and the story of the Powhatan"), PairBook("b", "Bees")),
        )
        assertEquals("p", ranked.first().book.id)
        assertEquals(listOf("b", "z"), ranked.drop(1).map { it.book.id })
    }

    @Test
    fun `the estimate is about three minutes per audio hour open and eleven locked`() {
        val e = pairEstimate(107 * 60_000L, audioBytes = 49_000_000, ebookBytes = 1_000_000, modelBytesMissing = 0, downloadBytes = 0, freeBytes = 1_000_000_000)
        assertEquals(6, e.minutesOpen)
        assertEquals(20, e.minutesLocked)
    }

    @Test
    fun `a very short book still says at least one minute`() {
        val e = pairEstimate(60_000L, 1, 1, 0, 0, Long.MAX_VALUE)
        assertEquals(1, e.minutesOpen)
        assertEquals(1, e.minutesLocked)
    }

    @Test
    fun `disk needed adds the model the download the audio copy and the epub and the import copy`() {
        val e = pairEstimate(3_600_000L, audioBytes = 100, ebookBytes = 10, modelBytesMissing = 44, downloadBytes = 100, freeBytes = 10_000)
        assertEquals(44 + 100 + 2 * (100 + 10), e.neededBytes)
        assertEquals(44 + 100 + 10, e.keptBytes)
        assertEquals(44, e.modelBytes)
    }

    @Test
    fun `enough space needs the free bytes to cover the peak`() {
        assertTrue(pairEstimate(3_600_000L, 100, 10, 0, 0, freeBytes = 220).enoughSpace)
        assertFalse(pairEstimate(3_600_000L, 100, 10, 0, 0, freeBytes = 219).enoughSpace)
    }

    private fun working(stage: PairStage = PairStage.Model, fraction: Float = 0f) = PairState.Working("p", "e", "a", stage, fraction)

    @Test
    fun `start from idle begins at the model stage and a second start while working is ignored`() {
        val s = PairState.Idle.reduce(PairEvent.Start("p", "e", "a"))
        assertEquals(working(), s)
        assertEquals(s, s.reduce(PairEvent.Start("q", "e2", "a2")))
    }

    @Test
    fun `progress moves forward only and is clamped`() {
        val s = working(PairStage.Speech, 0.4f)
        assertEquals(working(PairStage.Speech, 0.5f), s.reduce(PairEvent.Progress(PairStage.Speech, 0.5f)))
        assertEquals(s, s.reduce(PairEvent.Progress(PairStage.Model, 1f)))
        assertEquals(working(PairStage.Build, 1f), s.reduce(PairEvent.Progress(PairStage.Build, 7f)))
        assertEquals(PairState.Idle, PairState.Idle.reduce(PairEvent.Progress(PairStage.Speech, 0.5f)))
    }

    @Test
    fun `cancel from working is cancelled and a late fail is dropped`() {
        val c = working().reduce(PairEvent.Cancel)
        assertEquals(PairState.Cancelled("p", "e", "a"), c)
        assertEquals(c, c.reduce(PairEvent.Fail(PairFailure.Failed)))
        assertEquals(PairState.Idle, PairState.Idle.reduce(PairEvent.Cancel))
    }

    @Test
    fun `fail and finish from working end the job and a new start is allowed after each`() {
        val f = working().reduce(PairEvent.Fail(PairFailure.NotSameBook))
        assertEquals(PairState.Failed("p", "e", "a", PairFailure.NotSameBook), f)
        val d = working().reduce(PairEvent.Finish("n", "T (narrated)"))
        assertEquals(PairState.Done("p", "e", "a", "n", "T (narrated)"), d)
        listOf(f, d, PairState.Cancelled("p", "e", "a")).forEach { assertEquals(working(), it.reduce(PairEvent.Start("p", "e", "a"))) }
    }

    @Test
    fun `dismiss clears a finished state but not a running job`() {
        assertEquals(PairState.Idle, PairState.Failed("p", "e", "a", PairFailure.NoSpace).reduce(PairEvent.Dismiss))
        assertEquals(PairState.Idle, PairState.Done("p", "e", "a", "n").reduce(PairEvent.Dismiss))
        assertEquals(working(), working().reduce(PairEvent.Dismiss))
    }

    @Test
    fun `an edition imported after the person pressed stop ends as done with that edition`() {
        val cancelled = PairState.Working("e-a", "e", "a", PairStage.Import, 0f).reduce(PairEvent.Cancel)
        assertTrue(cancelled is PairState.Cancelled)
        assertEquals(PairState.Done("e-a", "e", "a", "n1", "T (narrated)"), cancelled.reduce(PairEvent.Finish("n1", "T (narrated)")))
    }

    @Test
    fun `a finish does not leave an idle or failed state`() {
        assertEquals(PairState.Idle, PairState.Idle.reduce(PairEvent.Finish("n1")))
        val failed = PairState.Failed("e-a", "e", "a", PairFailure.Failed)
        assertEquals(failed, failed.reduce(PairEvent.Finish("n1")))
    }

    @Test
    fun `a resumed pairing shows the time for the audio after its checkpoint`() {
        val full = pairEstimate(2 * 3_600_000L, 100, 10, 0, 0, 1_000)
        val resumed = resumeEstimate(full, 3_600_000L)
        assertEquals(3, resumed.minutesOpen)
        assertEquals(11, resumed.minutesLocked)
        assertEquals(full.neededBytes, resumed.neededBytes)
        assertEquals(full.keptBytes, resumed.keptBytes)
    }

    @Test
    fun `a checkpoint past the audio's end leaves the shortest estimate`() {
        val resumed = resumeEstimate(pairEstimate(3_600_000L, 100, 10, 0, 0, 1_000), 9_000_000L)
        assertEquals(1, resumed.minutesOpen)
        assertEquals(1, resumed.minutesLocked)
    }
}
