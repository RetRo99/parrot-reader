package com.retro99.reader.ui.tts

import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What refreshAutomaticQueue takes from the activity record and the settings (plan, Part 3). */
class TtsAutomaticQueueInputsTest {
    private val now = 30L * DAY

    private fun row(device: String, at: Long, chapter: String, entered: List<PrepareActivityEntry> = emptyList()) =
        PrepareActivityEntity(
            deviceId = device,
            bookId = "book",
            serverId = "server",
            chapterHref = chapter,
            lastActiveAtMs = at,
            lastListenedAtMs = at,
            voiceKind = "neural",
            voiceId = "kokoro:af_heart",
            modelVersion = "k1",
            rateHundredths = 150,
            pitchHundredths = 80,
            entered = entered,
        )

    @Test fun `jobs carry this phone's current voice settings and never the activity row's`() {
        val heardWith = row("other", now, "c1.xhtml")
        val settings = ReaderSettingsDomainModel(ttsVoiceId = null, ttsRate = 1.2f, ttsPitch = 0.9f)
        val identity = automaticJobIdentity(heardWith.bookId, heardWith.serverId, "c2.xhtml", settings) { null }

        assertEquals(
            TtsPreparationJobIdentity("book", "server", "c2.xhtml", voiceId = null, modelVersion = null, rateHundredths = 120, pitchHundredths = 90),
            identity,
        )
        assertEquals(TtsPreparationVoiceKind.SYSTEM, automaticVoiceKind(settings.ttsVoiceId))
    }

    @Test fun `a neural current voice keeps its id - active model version and coerced rate`() {
        val settings = ReaderSettingsDomainModel(ttsVoiceId = "kokoro:am_adam", ttsRate = 9f, ttsPitch = 1f)
        val identity = automaticJobIdentity("book", null, "c2.xhtml", settings) { voice -> "model-of-$voice" }

        assertEquals("kokoro:am_adam", identity.voiceId)
        assertEquals("model-of-kokoro:am_adam", identity.modelVersion)
        assertEquals(200, identity.rateHundredths)
        assertEquals(TtsPreparationVoiceKind.NEURAL, automaticVoiceKind(settings.ttsVoiceId))
    }

    @Test fun `charging time preparation never uses the own voice`() {
        assertEquals(false, automaticPreparationAllowed(OWN_VOICE_ID))
        assertEquals(false, automaticPreparationAllowed("ownvoice:anything"))
        assertEquals(true, automaticPreparationAllowed(null))
        assertEquals(true, automaticPreparationAllowed("kokoro:af_heart"))
        assertEquals(true, automaticPreparationAllowed("system:Anna"))
    }

    @Test fun `a removed chapter stays suppressed through page turns and returns on a newer chapter entry`() {
        val atRemoval = listOf(row("me", now - DAY, "c3.xhtml", entered = listOf(PrepareActivityEntry("c3.xhtml", now - DAY))))
        val removedAt = latestChapterEntryAt(atRemoval, "book")

        // Pages turned in the same chapter, here and on another phone: lastActiveAt moves, no entry.
        val pagesLater = atRemoval + row("other", now, "c3.xhtml")
        assertTrue(shouldSuppressAutomaticCandidate(latestChapterEntryAt(pagesLater, "book"), removedAt))

        // The other phone enters the next chapter.
        val entryLater = atRemoval + row("other", now, "c4.xhtml", entered = listOf(PrepareActivityEntry("c4.xhtml", now)))
        assertFalse(shouldSuppressAutomaticCandidate(latestChapterEntryAt(entryLater, "book"), removedAt))
    }

    @Test fun `an entry made before the removal that arrives later from another phone does not lift it`() {
        val removedAt = now
        val atRemoval = listOf(row("me", now - DAY, "c3.xhtml", entered = listOf(PrepareActivityEntry("c3.xhtml", now - DAY))))
        val checkpoint = automaticSuppressionCheckpoint(atRemoval, "book", removedAt)

        // The other phone entered c4 an hour before the removal; its row syncs in afterwards.
        val synced = atRemoval + row("other", now - 1, "c4.xhtml", entered = listOf(PrepareActivityEntry("c4.xhtml", now - HOUR)))
        assertTrue(shouldSuppressAutomaticCandidate(latestChapterEntryAt(synced, "book"), checkpoint))

        // A chapter entered after the removal lifts it.
        val after = synced + row("other", now + HOUR, "c5.xhtml", entered = listOf(PrepareActivityEntry("c5.xhtml", now + HOUR)))
        assertFalse(shouldSuppressAutomaticCandidate(latestChapterEntryAt(after, "book"), checkpoint))
    }

    @Test fun `a book with no chapter entry stays suppressed`() {
        assertTrue(shouldSuppressAutomaticCandidate(latestChapterEntryAt(listOf(row("me", now, "c1.xhtml")), "book"), 0L))
    }

    @Test fun `the checkpoint is the activity's current chapter on any phone`() {
        val rows = listOf(row("me", now - DAY, "c2.xhtml"), row("other", now, "c5.xhtml"))
        assertEquals("c5.xhtml", currentChapterOf(rows, "book"))
        assertEquals("c2.xhtml", currentChapterOf(visiblePrepareActivity(rows, "me", signedIn = false), "book"))
    }

    @Test fun `selection purges activity older than 14 days before reading it`() = runTest {
        val database = RecordingActivityDatabase(listOf(row("me", now, "c1.xhtml")))

        assertEquals(1, database.forSelection(now).size)
        assertEquals(listOf(now - 14 * DAY), database.purgedBefore)
        assertEquals(PREPARE_ACTIVITY_RETENTION_MS, 14 * DAY)
    }

    private class RecordingActivityDatabase(private val rows: List<PrepareActivityEntity>) : PrepareActivityDatabase {
        val purgedBefore = mutableListOf<Long>()
        override fun observeAll(): Flow<List<PrepareActivityEntity>> = flowOf(rows)
        override suspend fun getAll() = rows
        override suspend fun get(deviceId: String, bookId: String, serverId: String) = null
        override suspend fun upsert(activity: PrepareActivityEntity) = Unit
        override suspend fun upsertIfNewer(activity: PrepareActivityEntity) = false
        override suspend fun setRemoteRevision(deviceId: String, bookId: String, serverId: String, revision: Long) = Unit
        override suspend fun purgeOlderThan(cutoffMs: Long) { purgedBefore += cutoffMs }
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1_000
        const val HOUR = 60L * 60 * 1_000
    }
}
