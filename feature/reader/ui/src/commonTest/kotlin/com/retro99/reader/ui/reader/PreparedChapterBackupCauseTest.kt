package com.retro99.reader.ui.reader

import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import resources.translations.reader_tts_prepared_cloud_auto_books_off
import resources.translations.reader_tts_prepared_cloud_not_allowed
import resources.translations.reader_tts_prepared_cloud_uploads_off
import resources.translations.reader_tts_prepared_cloud_waiting_wifi

/**
 * The designer's answer 9: the backup line of a ready chapter names its one real cause,
 * found from the backup queue's own gates in their order, with that cause's action.
 */
class PreparedChapterBackupCauseTest {

    private val ready = PreparedChapterBackupInputs(
        signedIn = true,
        uploadsAllowed = true,
        hasUploadConsent = true,
        autoBackupEnabled = true,
        onUnmeteredNetwork = true,
        bookBackedUp = true,
        chapterComplete = true,
    )

    private fun line(inputs: PreparedChapterBackupInputs) =
        preparedChapterCloudUi(PreparedChapterCloudInputs(backup = preparedChapterBackupState(inputs)))

    @Test fun `no upload consent says uploads are off and offers Turn on`() {
        val line = checkNotNull(line(ready.copy(hasUploadConsent = false)))
        assertEquals(StringRes.reader_tts_prepared_cloud_uploads_off, line.status)
        assertEquals(PreparedChapterAction.TURN_ON_UPLOADS, line.action)
    }

    @Test fun `consent comes before the switch - as in the backup queue`() {
        val inputs = ready.copy(hasUploadConsent = false, autoBackupEnabled = false, onUnmeteredNetwork = false)
        assertEquals(PreparedChapterBackupState.ConsentMissing, preparedChapterBackupState(inputs))
    }

    @Test fun `Add new books automatically off says so and offers Settings`() {
        val line = checkNotNull(line(ready.copy(autoBackupEnabled = false, onUnmeteredNetwork = false)))
        assertEquals(StringRes.reader_tts_prepared_cloud_auto_books_off, line.status)
        assertEquals(PreparedChapterAction.OPEN_CLOUD_SETTINGS, line.action)
    }

    @Test fun `off Wi-Fi it backs up on Wi-Fi - quietly and with nothing to press`() {
        val line = checkNotNull(line(ready.copy(onUnmeteredNetwork = false)))
        assertEquals(StringRes.reader_tts_prepared_cloud_waiting_wifi, line.status)
        assertNull(line.action)
        assertFalse(line.isError)
    }

    @Test fun `only an account that really cannot upload says backup is not available`() {
        val cannot = checkNotNull(line(ready.copy(uploadsAllowed = false, hasUploadConsent = false)))
        assertEquals(StringRes.reader_tts_prepared_cloud_not_allowed, cannot.status)
        assertNull(cannot.action)
        assertEquals(PreparedChapterBackupState.ConsentMissing, preparedChapterBackupState(ready.copy(hasUploadConsent = false)))
    }

    @Test fun `with book storage off an account that cannot upload gets no backup line`() {
        val inputs = PreparedChapterCloudInputs(
            backup = preparedChapterBackupState(ready.copy(uploadsAllowed = false, hasUploadConsent = false)),
        )
        assertNull(preparedChapterCloudUi(inputs, bookStorageEnabled = false))
    }

    @Test fun `a chapter that is not finished has no backup line about the gates`() {
        for (inputs in listOf(
            ready.copy(chapterComplete = false, hasUploadConsent = false),
            ready.copy(chapterComplete = false, autoBackupEnabled = false),
            ready.copy(chapterComplete = false, uploadsAllowed = false),
        )) {
            assertEquals(PreparedChapterBackupState.NotApplicable, preparedChapterBackupState(inputs))
        }
    }
}
