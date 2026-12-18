package com.retro99.reader.ui.reader

import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import resources.translations.*

/** The copy sweep: the reader says nothing about prepared audio in Parrot Cloud while book storage is off. */
class CloudSyncOnlySweepTest {
    private val everyDownloadState = PreparedChapterDownloadState.entries
    private val everyBackupState = PreparedChapterBackupState.entries

    @Test
    fun `no cloud line shows for any download or backup state while book storage is off`() {
        everyDownloadState.forEach { download ->
            everyBackupState.forEach { backup ->
                val inputs = PreparedChapterCloudInputs(
                    backup = backup,
                    download = download,
                    cloudAudio = PreparedChapterCloudAudio(sizeBytes = 1_000_000L, forCurrentSettings = true),
                )
                assertNull(preparedChapterCloudUi(inputs, bookStorageEnabled = false), "$download / $backup")
            }
        }
    }

    @Test
    fun `with book storage on a cloud copy and a backup still have their lines`() {
        val available = PreparedChapterCloudInputs(
            download = PreparedChapterDownloadState.AvailableInCloud,
            cloudAudio = PreparedChapterCloudAudio(sizeBytes = 1_000_000L, forCurrentSettings = true),
        )
        assertEquals(StringRes.reader_tts_prepared_cloud_available, preparedChapterCloudUi(available, true)?.status)
        val backedUp = PreparedChapterCloudInputs(backup = PreparedChapterBackupState.BackedUp)
        assertEquals(StringRes.reader_tts_prepared_cloud_backed_up, preparedChapterCloudUi(backedUp, true)?.status)
    }

    @Test
    fun `the delete dialog names Parrot Cloud only with book storage on`() {
        val backedUp = PreparedChapterCloudInputs(backup = PreparedChapterBackupState.BackedUp)

        assertEquals(PreparedChapterDeleteDialog.THIS_PHONE_OR_EVERYWHERE, preparedChapterDeleteDialog(backedUp, bookStorageEnabled = true))
        assertEquals(PreparedChapterDeleteDialog.SINGLE, preparedChapterDeleteDialog(backedUp, bookStorageEnabled = false))
        assertEquals(true, preparedChapterDeleteRemovesCloudCopy(backedUp, bookStorageEnabled = true))
        assertEquals(false, preparedChapterDeleteRemovesCloudCopy(backedUp, bookStorageEnabled = false))
    }

    @Test
    fun `the getting-it-from-Parrot-Cloud row shows only with book storage on`() {
        val inputs = PreparedChapterCloudInputs(
            automaticDownload = PreparedChapterCloudDownloadProgress(receivedBytes = 10, totalBytes = 100),
        )

        assertNotNull(preparedChapterCloudProgressRow(inputs, bookStorageEnabled = true))
        assertNull(preparedChapterCloudProgressRow(inputs, bookStorageEnabled = false))
        assertNull(preparedChapterCloudProgressRow(PreparedChapterCloudInputs(), bookStorageEnabled = true))
    }

    @Test
    fun `the voice-missing note says prepared audio from Parrot Cloud only with book storage on`() {
        assertEquals(StringRes.reader_tts_voice_missing_prepared_sub, preparedVoiceMissingSub(bookStorageEnabled = true))
        assertEquals(StringRes.reader_tts_voice_missing_prepared_sub_sync_only, preparedVoiceMissingSub(bookStorageEnabled = false))
    }

    @Test
    fun `a queue chapter coming from Parrot Cloud says so only with book storage on`() {
        val entry = ChapterAudioQueueEntry(
            jobId = "j", chapterHref = "c.xhtml", chapterTitle = "One", bookTitle = "A Book",
            startSentenceIndex = 0, isRunning = true, isDownloadingFromCloud = true,
        )
        val on = chapterAudioQueueUi(listOf(entry), running = null, bookStorageEnabled = true)
        val off = chapterAudioQueueUi(listOf(entry), running = null, bookStorageEnabled = false)

        assertEquals(StringRes.reader_tts_queue_from_cloud, on.now?.sub)
        assertEquals(StringRes.reader_tts_queue_row_book, off.now?.sub)
    }
}
