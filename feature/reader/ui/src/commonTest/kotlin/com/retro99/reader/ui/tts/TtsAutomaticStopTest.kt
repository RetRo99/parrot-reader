package com.retro99.reader.ui.tts

import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.database.api.tts.TtsAutomaticPreparationDatabase
import com.retro99.database.api.tts.TtsAutomaticPreparationSkip
import com.retro99.database.api.tts.TtsAutomaticPreparationSummary
import com.retro99.database.api.tts.TtsPreparationJobEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The reader's Stop ([TtsChapterAudioQueue.cancelActive]) on a running automatic chapter keeps
 * it out of the next automatic refresh, as × does; a newer chapter entry lets it back.
 * Chapters queued by hand take none of the automatic slots.
 */
class TtsAutomaticStopTest {

    private val jobs = TtsPreparationQueueRunnerTest.FakeJobs()
    private val automatic = FakeAutomatic()
    private val hrefs = listOf("c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml", "c5.xhtml", "c6.xhtml")

    @Test
    fun `Stop on a running automatic chapter keeps it out until a newer entry`() = runTest {
        val stoppedAt = NOW
        val before = listOf(activity(enteredAt = NOW - 1_000))
        jobs.rows += job("c2.xhtml")

        stopRunningPreparation(
            jobs,
            suppress = { job -> suppressAutomaticJob(job, automatic, before, stoppedAt) },
            remove = jobs::remove,
        )

        assertTrue(jobs.rows.isEmpty())
        assertEquals(listOf("c3.xhtml", "c4.xhtml", "c5.xhtml"), refresh(before, NOW + 10))

        val after = listOf(activity(enteredAt = NOW + 5_000))
        assertEquals(listOf("c2.xhtml", "c3.xhtml", "c4.xhtml"), refresh(after, NOW + 6_000))
    }

    @Test
    fun `chapters queued by hand take none of the automatic slots`() = runTest {
        val rows = listOf(activity(enteredAt = NOW - 1_000))
        val queued = listOf(
            job("c2.xhtml", TtsPreparationJobOrigin.MANUAL),
            job("c3.xhtml#part", TtsPreparationJobOrigin.MANUAL, TtsPreparationJobStatus.QUEUED),
            job("c4.xhtml", TtsPreparationJobOrigin.AUTOMATIC, TtsPreparationJobStatus.QUEUED),
            job("c5.xhtml", TtsPreparationJobOrigin.MANUAL, TtsPreparationJobStatus.QUEUED, bookId = "book-2"),
        ).map { it.toJob() }

        assertEquals(listOf("c2.xhtml", "c3.xhtml", "c4.xhtml"), refresh(rows, NOW))
        assertEquals(listOf("c4.xhtml", "c5.xhtml", "c6.xhtml"), refresh(rows, NOW, queued))
    }

    /** refreshAutomaticQueue's selection for one local book: skips and hand-queued chapters out, then candidates. */
    private suspend fun refresh(
        rows: List<PrepareActivityEntity>,
        now: Long,
        queued: List<TtsPreparationJob> = emptyList(),
    ): List<String> {
        val active = chooseActiveBooks(rows, now, DEVICE, signedIn = false, hasListenedWithDeviceVoice = true)
        val ineligible = mutableSetOf<String>()
        applyAutomaticSkips(automatic.observeSkips().first(), active.single(), automatic, ineligible)
        ineligible += handQueuedChapterHrefs(queued, active.single())
        return chooseAutomaticChapterCandidates(
            active, listOf(TtsAutomaticBook(BOOK, hrefs, ineligible)), now, systemVoiceIdentity = null,
        ).map { it.href }
    }

    private fun activity(enteredAt: Long) = PrepareActivityEntity(
        deviceId = DEVICE,
        bookId = BOOK,
        serverId = SERVER,
        chapterHref = "c1.xhtml",
        lastActiveAtMs = enteredAt,
        lastListenedAtMs = enteredAt,
        entered = listOf(PrepareActivityEntry("c1.xhtml", enteredAt)),
    )

    private fun job(
        href: String,
        origin: TtsPreparationJobOrigin = TtsPreparationJobOrigin.AUTOMATIC,
        status: TtsPreparationJobStatus = TtsPreparationJobStatus.RUNNING,
        bookId: String = BOOK,
    ) = TtsPreparationJobEntity(
        jobId = "job-$bookId-$href",
        bookId = bookId,
        serverId = SERVER,
        chapterHref = href,
        chapterTitle = "Chapter",
        voiceId = "kokoro:heart",
        modelVersion = "v1",
        rateHundredths = 100,
        pitchHundredths = 100,
        voiceKind = "neural",
        startSentenceIndex = 0,
        origin = origin.storedValue,
        sequence = 1,
        status = status.storedValue,
        attemptCount = 0,
        extractionVersion = 1,
        createdAtMs = 1,
        updatedAtMs = 1,
    )

    private class FakeAutomatic : TtsAutomaticPreparationDatabase {
        val skips = MutableStateFlow<List<TtsAutomaticPreparationSkip>>(emptyList())
        override fun observeSkips(): Flow<List<TtsAutomaticPreparationSkip>> = skips
        override suspend fun suppress(skip: TtsAutomaticPreparationSkip) {
            skips.value = skips.value + skip
        }
        override suspend fun clearSuppression(bookId: String, serverId: String?, chapterHref: String) {
            skips.value = skips.value.filterNot {
                it.bookId == bookId && it.serverId == serverId.orEmpty() && it.chapterHref == chapterHref
            }
        }
        override fun observeSummary(): Flow<TtsAutomaticPreparationSummary?> = flowOf(null)
        override suspend fun recordSuccessfulChapter(
            completedAtMs: Long,
            localNightKey: String,
            bookId: String,
            fromCloud: Boolean,
        ) = Unit
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val BOOK = "book-1"
        const val SERVER = "parrot-cloud"
        const val DEVICE = "this-phone"
    }
}
