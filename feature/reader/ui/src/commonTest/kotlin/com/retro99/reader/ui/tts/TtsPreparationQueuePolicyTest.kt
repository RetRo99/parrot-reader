package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The queue's rules, kept pure so every one of them is a test rather than something found
 * on a phone: at most ten jobs, one active, what the user asked for before what was picked
 * automatically, no duplicates, and a job that can never succeed dropped with a reason
 * instead of retried for ever.
 */
class TtsPreparationQueuePolicyTest {

    // --- order ----------------------------------------------------------------------------

    @Test fun `the running job comes first - whatever its origin or sequence`() {
        val queue = preparationQueueOrder(
            listOf(
                job("a", sequence = 1),
                job("b", sequence = 2, status = TtsPreparationJobStatus.RUNNING),
            ),
        )
        assertEquals(listOf("b", "a"), queue.map { it.jobId })
    }

    @Test fun `what the user asked for comes before what was picked automatically`() {
        val queue = preparationQueueOrder(
            listOf(
                job("auto-1", sequence = 1, origin = TtsPreparationJobOrigin.AUTOMATIC),
                job("auto-2", sequence = 2, origin = TtsPreparationJobOrigin.AUTOMATIC),
                job("manual", sequence = 9),
            ),
        )
        assertEquals(listOf("manual", "auto-1", "auto-2"), queue.map { it.jobId })
    }

    @Test fun `within one origin it is the order they were asked for`() {
        val queue = preparationQueueOrder(
            listOf(job("third", sequence = 30), job("first", sequence = 10), job("second", sequence = 20)),
        )
        assertEquals(listOf("first", "second", "third"), queue.map { it.jobId })
    }

    @Test fun `an empty queue has no order and no next job`() {
        assertEquals(emptyList(), preparationQueueOrder(emptyList()))
        assertNull(nextPreparationJob(emptyList()))
    }

    @Test fun `the next job is the running one if there is one - and the first waiting one if not`() {
        val running = job("running", sequence = 5, status = TtsPreparationJobStatus.RUNNING)
        assertEquals("running", nextPreparationJob(listOf(job("a", sequence = 1), running))?.jobId)
        assertEquals("a", nextPreparationJob(listOf(job("a", sequence = 1), job("b", sequence = 2)))?.jobId)
    }

    @Test fun `how many chapters are ahead of a queued one`() {
        val jobs = listOf(
            job("running", sequence = 1, status = TtsPreparationJobStatus.RUNNING),
            job("next", sequence = 2),
            job("mine", sequence = 3),
        )
        // The design's "In the queue · <n> chapter(s) ahead" counts everything before it,
        // the one preparing now included: it has to finish first too.
        assertEquals(2, preparationJobsAhead(jobs, "mine"))
        assertEquals(1, preparationJobsAhead(jobs, "next"))
        assertEquals(0, preparationJobsAhead(jobs, "running"))
        assertEquals(0, preparationJobsAhead(jobs, "not-in-the-queue"))
    }

    // --- admission ------------------------------------------------------------------------

    @Test fun `a chapter nobody has asked for is queued`() {
        assertEquals(
            TtsPreparationQueueAdmission.QUEUED,
            admitPreparationJob(existing = emptyList(), identity = identity("c1.xhtml")),
        )
    }

    @Test fun `the same chapter with the same settings is already queued`() {
        assertEquals(
            TtsPreparationQueueAdmission.ALREADY_QUEUED,
            admitPreparationJob(listOf(job("a", href = "c1.xhtml")), identity("c1.xhtml")),
        )
    }

    @Test fun `the chapter that is running now is already queued - not a second job`() {
        assertEquals(
            TtsPreparationQueueAdmission.ALREADY_QUEUED,
            admitPreparationJob(
                listOf(job("a", href = "c1.xhtml", status = TtsPreparationJobStatus.RUNNING)),
                identity("c1.xhtml"),
            ),
        )
    }

    @Test fun `ten jobs is full - and the one running counts`() {
        val nine = (1..9).map { number -> job("j$number", href = "c$number.xhtml", sequence = number.toLong()) }
        val running = job("r", href = "c0.xhtml", sequence = 0, status = TtsPreparationJobStatus.RUNNING)
        assertEquals(
            TtsPreparationQueueAdmission.QUEUED,
            admitPreparationJob(nine, identity("c10.xhtml")),
        )
        assertEquals(
            TtsPreparationQueueAdmission.QUEUE_FULL,
            admitPreparationJob(nine + running, identity("c10.xhtml")),
        )
    }

    @Test fun `a full queue still says already queued for something in it`() {
        // Which matters: the row should offer Remove, not "the queue is full".
        val ten = (1..10).map { number -> job("j$number", href = "c$number.xhtml", sequence = number.toLong()) }
        assertEquals(
            TtsPreparationQueueAdmission.ALREADY_QUEUED,
            admitPreparationJob(ten, identity("c3.xhtml")),
        )
    }

    // --- identity -------------------------------------------------------------------------

    @Test fun `the same href for a different book is a different job`() {
        assertEquals(
            TtsPreparationQueueAdmission.QUEUED,
            admitPreparationJob(
                listOf(job("a", href = "c1.xhtml", bookId = "book-1")),
                identity("c1.xhtml", bookId = "book-2"),
            ),
        )
    }

    @Test fun `the same book on a different server is a different job`() {
        assertEquals(
            TtsPreparationQueueAdmission.QUEUED,
            admitPreparationJob(
                listOf(job("a", href = "c1.xhtml", serverId = "parrot-cloud")),
                identity("c1.xhtml", serverId = null),
            ),
        )
    }

    @Test fun `the same chapter with another voice - rate or pitch is a different job`() {
        val queued = listOf(job("a", href = "c1.xhtml"))
        assertEquals(
            TtsPreparationQueueAdmission.QUEUED,
            admitPreparationJob(queued, identity("c1.xhtml", voiceId = "kokoro:bella")),
        )
        assertEquals(
            TtsPreparationQueueAdmission.QUEUED,
            admitPreparationJob(queued, identity("c1.xhtml", rateHundredths = 120)),
        )
        assertEquals(
            TtsPreparationQueueAdmission.QUEUED,
            admitPreparationJob(queued, identity("c1.xhtml", pitchHundredths = 120)),
        )
        assertEquals(
            TtsPreparationQueueAdmission.QUEUED,
            admitPreparationJob(queued, identity("c1.xhtml", modelVersion = "v2")),
        )
    }

    @Test fun `a different start sentence is the same job - because it is the same audio`() {
        // The store has one folder and one manifest per chapter, so two starts cannot be two
        // jobs; the one already queued will fill the whole chapter in either case.
        assertEquals(
            TtsPreparationQueueAdmission.ALREADY_QUEUED,
            admitPreparationJob(
                listOf(job("a", href = "c1.xhtml", startSentenceIndex = 0)),
                identity("c1.xhtml"),
            ),
        )
    }

    // --- drop reasons ---------------------------------------------------------------------

    @Test fun `a job whose book has gone is dropped`() {
        assertEquals(
            TtsPreparationDropReason.BOOK_DELETED,
            preparationJobDrop(job("a"), world(hasBook = false)),
        )
    }

    @Test fun `a job whose voice pack has gone is dropped`() {
        assertEquals(
            TtsPreparationDropReason.VOICE_PACK_MISSING,
            preparationJobDrop(job("a"), world(hasVoice = false)),
        )
    }

    @Test fun `a job whose voice terms are no longer accepted is dropped`() {
        assertEquals(
            TtsPreparationDropReason.TERMS_NOT_ACCEPTED,
            preparationJobDrop(job("a"), world(hasAcceptedTerms = false)),
        )
    }

    @Test fun `a chapter with no text is dropped rather than retried for ever`() {
        assertEquals(
            TtsPreparationDropReason.CHAPTER_TEXT_UNAVAILABLE,
            preparationJobDrop(job("a"), world(hasChapterText = false)),
        )
    }

    @Test fun `a job that has failed three times is dropped`() {
        assertNull(preparationJobDrop(job("a", attemptCount = 2), world()))
        assertEquals(
            TtsPreparationDropReason.TOO_MANY_ATTEMPTS,
            preparationJobDrop(job("a", attemptCount = 3), world()),
        )
    }

    @Test fun `a job with nothing wrong with it is not dropped`() {
        assertNull(preparationJobDrop(job("a"), world()))
    }

    @Test fun `a missing book is reported before a missing voice - because it is the plainer fact`() {
        assertEquals(
            TtsPreparationDropReason.BOOK_DELETED,
            preparationJobDrop(job("a"), world(hasBook = false, hasVoice = false)),
        )
    }

    // --- helpers --------------------------------------------------------------------------

    @Test fun `a request that throws after a remove still ends with every chapter in the new voice`() = runTest {
        val asked = mutableListOf<TtsPreparationRequest>()
        var calls = 0
        assertFailsWith<IllegalStateException> {
            followChosenVoice(
                queue = listOf(job("a", href = "c1.xhtml"), job("b", href = "c2.xhtml", sequence = 2)),
                bookId = "book-1",
                chosen = identity("", voiceId = "supertonic:0"),
                voiceKind = TtsPreparationVoiceKind.NEURAL,
                remove = { true },
                request = { r ->
                    if (calls++ == 0) error("database busy")
                    asked += r
                    TtsPreparationQueueAdmission.QUEUED
                },
            )
        }
        assertEquals(listOf("c1.xhtml", "c2.xhtml"), asked.map { it.identity.chapterHref })
        assertEquals(setOf("supertonic:0"), asked.map { it.identity.voiceId }.toSet())
    }

    @Test fun `a follow cut by a timeout after a remove still ends with every chapter in the new voice`() = runTest {
        val asked = mutableListOf<TtsPreparationRequest>()
        var calls = 0
        withTimeoutOrNull(1_000) {
            followChosenVoice(
                queue = listOf(job("a", href = "c1.xhtml"), job("b", href = "c2.xhtml", sequence = 2)),
                bookId = "book-1",
                chosen = identity("", voiceId = "supertonic:0"),
                voiceKind = TtsPreparationVoiceKind.NEURAL,
                remove = { true },
                request = { r ->
                    if (calls++ == 0) delay(60_000)
                    asked += r
                    TtsPreparationQueueAdmission.QUEUED
                },
            )
        }
        assertEquals(listOf("c1.xhtml", "c2.xhtml"), asked.map { it.identity.chapterHref })
        assertEquals(setOf("supertonic:0"), asked.map { it.identity.voiceId }.toSet())
    }

    private fun identity(
        href: String,
        bookId: String = "book-1",
        serverId: String? = "parrot-cloud",
        voiceId: String? = "kokoro:heart",
        modelVersion: String? = "v1",
        rateHundredths: Int = 100,
        pitchHundredths: Int = 100,
    ) = TtsPreparationJobIdentity(
        bookId = bookId,
        serverId = serverId,
        chapterHref = href,
        voiceId = voiceId,
        modelVersion = modelVersion,
        rateHundredths = rateHundredths,
        pitchHundredths = pitchHundredths,
    )

    private fun job(
        jobId: String,
        href: String = "c1.xhtml",
        bookId: String = "book-1",
        serverId: String? = "parrot-cloud",
        sequence: Long = 1,
        origin: TtsPreparationJobOrigin = TtsPreparationJobOrigin.MANUAL,
        status: TtsPreparationJobStatus = TtsPreparationJobStatus.QUEUED,
        startSentenceIndex: Int = 0,
        attemptCount: Int = 0,
    ) = TtsPreparationJob(
        jobId = jobId,
        identity = identity(href, bookId = bookId, serverId = serverId),
        chapterTitle = null,
        voiceKind = TtsPreparationVoiceKind.NEURAL,
        startSentenceIndex = startSentenceIndex,
        origin = origin,
        sequence = sequence,
        status = status,
        attemptCount = attemptCount,
        extractionVersion = 1,
    )

    private fun world(
        hasBook: Boolean = true,
        hasVoice: Boolean = true,
        hasAcceptedTerms: Boolean = true,
        hasChapterText: Boolean = true,
    ) = TtsPreparationJobWorld(
        hasBook = hasBook,
        hasVoice = hasVoice,
        hasAcceptedTerms = hasAcceptedTerms,
        hasChapterText = hasChapterText,
    )
}

class ChosenVoiceAnswerTest {
    @Test fun `QA-BUG-1203 a gone book moved job answers UNAVAILABLE for a chapter not among them`() {
        val job = TtsPreparationJob(
            jobId = "j1",
            identity = TtsPreparationJobIdentity("b", "s", "c1.xhtml", "v", "m", 100, 100),
            chapterTitle = "C",
            voiceKind = TtsPreparationVoiceKind.NEURAL,
            startSentenceIndex = 0,
            origin = TtsPreparationJobOrigin.MANUAL,
            sequence = 1,
            status = TtsPreparationJobStatus.QUEUED,
            attemptCount = 0,
            extractionVersion = 1,
        )
        assertEquals(
            TtsChapterPreparationRequest.UNAVAILABLE,
            chosenVoiceAnswerForMoved(listOf(job to TtsPreparationQueueAdmission.BOOK_DELETED), "asked.xhtml"),
        )
    }

    @Test fun `QA-BUG-1197 a deleted book answers UNAVAILABLE for the asked chapter`() {
        assertEquals(
            TtsChapterPreparationRequest.UNAVAILABLE,
            chosenVoiceAnswer(TtsPreparationQueueAdmission.BOOK_DELETED),
        )
    }

    @Test fun `a full queue and a queued chapter keep their answers`() {
        assertEquals(
            TtsChapterPreparationRequest.QUEUE_FULL,
            chosenVoiceAnswer(TtsPreparationQueueAdmission.QUEUE_FULL),
        )
        assertEquals(TtsChapterPreparationRequest.QUEUED, chosenVoiceAnswer(TtsPreparationQueueAdmission.QUEUED))
        assertEquals(TtsChapterPreparationRequest.QUEUED, chosenVoiceAnswer(null))
    }
}
