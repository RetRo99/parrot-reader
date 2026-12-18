package com.retro99.reader.ui.reader

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import com.retro99.reader.ui.tts.TtsPreparationJob
import com.retro99.reader.ui.tts.TtsPreparationJobIdentity
import com.retro99.reader.ui.tts.TtsPreparationJobOrigin
import com.retro99.reader.ui.tts.TtsPreparationJobStatus
import com.retro99.reader.ui.tts.TtsPreparationVoiceKind
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import resources.translations.reader_tts_device_word_phone
import resources.translations.reader_tts_device_word_tablet
import resources.translations.reader_tts_queue_a11y_status_another_device
import resources.translations.reader_tts_queue_a11y_status_other_device
import resources.translations.reader_tts_queue_row_another_device
import resources.translations.reader_tts_queue_row_other_device
import resources.translations.reader_tts_queue_row_waits_for_charging

/** A chapter another of the person's devices is preparing (designer item 2). */
class ChapterAudioQueueHeldTest {

    private fun job(id: String, status: TtsPreparationJobStatus = TtsPreparationJobStatus.QUEUED) = TtsPreparationJob(
        jobId = id,
        identity = TtsPreparationJobIdentity("book-1", null, "$id.xhtml", null, null, 100, 100),
        chapterTitle = "Chapter $id",
        voiceKind = TtsPreparationVoiceKind.SYSTEM,
        startSentenceIndex = 0,
        origin = TtsPreparationJobOrigin.AUTOMATIC,
        sequence = 0,
        status = status,
        attemptCount = 0,
        extractionVersion = 1,
    )

    private suspend fun ui(held: Map<String, String?>, vararg jobs: TtsPreparationJob): ChapterAudioQueueUi =
        chapterAudioQueueUi(
            chapterAudioQueueEntries(jobs.toList(), isDownloadingFromCloud = { false }, held = held) { "Emma" },
            running = null,
        )

    @Test fun `a held chapter says which of the person's devices is preparing it`() = runTest {
        val row = ui(mapOf("a" to "phone"), job("a")).whileCharging.single()

        assertEquals(StringRes.reader_tts_queue_row_other_device, row.sub)
        assertEquals(listOf<Any>("Emma", StringRes.reader_tts_device_word_phone), row.subArgs)
        val held = row.held!!
        assertEquals(StringRes.reader_tts_queue_a11y_status_other_device, held.a11yStatus)
        assertEquals(listOf<Any>(StringRes.reader_tts_device_word_phone), held.a11yStatusArgs)
        assertEquals("Chapter a", row.chapterTitle)
        assertEquals("Emma", row.bookTitle)

        val tablet = ui(mapOf("a" to "tablet"), job("a")).whileCharging.single()
        assertEquals(listOf<Any>("Emma", StringRes.reader_tts_device_word_tablet), tablet.subArgs)
    }

    @Test fun `an unknown device word says another device`() = runTest {
        val row = ui(mapOf("a" to null), job("a")).whileCharging.single()

        assertEquals(StringRes.reader_tts_queue_row_another_device, row.sub)
        assertEquals(listOf<Any>("Emma"), row.subArgs)
        assertEquals(StringRes.reader_tts_queue_a11y_status_another_device, row.held!!.a11yStatus)
        assertEquals(emptyList(), row.held!!.a11yStatusArgs)
    }

    @Test fun `a held row has no remove action and shows the cloud-sync icon`() = runTest {
        val row = ui(mapOf("a" to "phone"), job("a")).whileCharging.single()

        assertFalse(row.canRemove)
        assertFalse(row.waitsForCharging)
        assertEquals(Icons.Default.CloudSync, row.held!!.icon)
    }

    @Test fun `when the claim lapses the row is an ordinary waiting row again`() = runTest {
        val row = ui(emptyMap(), job("a")).whileCharging.single()

        assertNull(row.held)
        assertTrue(row.canRemove)
        assertEquals(StringRes.reader_tts_queue_row_waits_for_charging, row.sub)
    }

    @Test fun `the running moment of its cloud-first try does not change a held row`() = runTest {
        val queued = ui(mapOf("a" to "phone"), job("a"), job("b"))
        val running = ui(mapOf("a" to "phone"), job("a", TtsPreparationJobStatus.RUNNING), job("b"))

        assertNull(running.now)
        assertEquals(queued, running)
        assertEquals(
            ChapterAudioQueueSummary(preparing = 0, waiting = 2),
            chapterAudioQueueSummary(
                chapterAudioQueueEntries(
                    listOf(job("a", TtsPreparationJobStatus.RUNNING), job("b")),
                    isDownloadingFromCloud = { false },
                    held = mapOf("a" to "phone"),
                ) { "Emma" },
            ),
        )
    }

    @Test fun `the seconds between two slices never show a held chapter as being prepared`() = runTest {
        val entries = chapterAudioQueueEntries(listOf(job("a"), job("b")), { false }, held = mapOf("a" to "phone")) { "Emma" }

        val paused = entries.withAutomaticPause(AutomaticPreparationPause(null, null))

        assertEquals(entries, paused)
    }

    @Test fun `a chapter that arrived by cloud first has left the queue`() = runTest {
        val ui = ui(mapOf("a" to "phone"), job("b"))

        assertEquals(listOf("b"), ui.whileCharging.map(ChapterAudioQueueRow::jobId))
    }
}
