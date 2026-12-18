package com.retro99.reader.ui.tts

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.PreparedChapterClaim
import com.retro99.books.domain.PreparedChapterClaimResult
import com.retro99.books.domain.PreparedChapterClaims
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A held entry leaves the map when the other device's claim runs out, even with no slice. */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsAutomaticChapterClaimsTest {
    private var answer: PreparedChapterClaimResult = PreparedChapterClaimResult.Held("tablet", 600)
    private var others: List<PreparedChapterClaim> = emptyList()
    private var canBackUp = true

    private val port = object : PreparedChapterClaims {
        override suspend fun claim(libraryBookId: String, relativePath: String, deviceId: String, deviceKind: String?) =
            answer
        override suspend fun release(libraryBookId: String, relativePath: String, deviceId: String) = true
        override suspend fun heldByOthers(libraryBookId: String, deviceId: String) = others
    }

    private fun TestScope.claims() = TtsAutomaticChapterClaims(
        port = port,
        deviceId = { "me" },
        deviceKind = { "phone" },
        canBackUp = { canBackUp },
        relativePath = { job -> "path-${job.identity.chapterHref}" },
        expiryScope = backgroundScope,
    )

    private val job = TtsPreparationJob(
        jobId = "job-1",
        identity = TtsPreparationJobIdentity("book-1", LOCAL_SERVER_ID, "c1.xhtml", null, null, 100, 100),
        chapterTitle = "One",
        voiceKind = TtsPreparationVoiceKind.SYSTEM,
        startSentenceIndex = 0,
        origin = TtsPreparationJobOrigin.AUTOMATIC,
        sequence = 0,
        status = TtsPreparationJobStatus.QUEUED,
        attemptCount = 0,
        extractionVersion = 1,
    )

    private fun TestScope.after(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test fun `a held entry leaves when its claim's time runs out`() = runTest {
        val claims = claims()
        claims.slice(listOf(job)).mayGenerate(job)
        assertEquals(mapOf("job-1" to "tablet"), claims.held.value)

        after(599_999)
        assertEquals(mapOf("job-1" to "tablet"), claims.held.value)
        after(2)
        assertEquals(emptyMap(), claims.held.value)
    }

    @Test fun `a slice that sees the claim renewed keeps the entry for the new time`() = runTest {
        val claims = claims()
        claims.slice(listOf(job)).mayGenerate(job)
        after(300_000)
        claims.slice(listOf(job)).mayGenerate(job)

        after(599_000)
        assertEquals(mapOf("job-1" to "tablet"), claims.held.value)
        after(1_001)
        assertEquals(emptyMap(), claims.held.value)
    }

    @Test fun `a claim seen in the other devices' list expires the same way`() = runTest {
        canBackUp = false
        others = listOf(PreparedChapterClaim("path-c1.xhtml", "other", null, secondsLeft = 60))
        val claims = claims()
        claims.slice(listOf(job)).mayGenerate(job)
        assertEquals(mapOf<String, String?>("job-1" to null), claims.held.value)

        after(60_001)
        assertEquals(emptyMap(), claims.held.value)
    }
}
