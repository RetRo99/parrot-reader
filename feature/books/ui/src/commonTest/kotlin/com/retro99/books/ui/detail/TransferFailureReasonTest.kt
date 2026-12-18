package com.retro99.books.ui.detail

import com.retro99.translations.StringRes
import resources.translations.cloud_backup_reason_file_too_large
import resources.translations.cloud_backup_reason_generic
import resources.translations.cloud_backup_reason_narrated_edition
import resources.translations.cloud_backup_reason_backups_suspended
import resources.translations.cloud_backup_reason_quota_exceeded
import resources.translations.cloud_backup_reason_protected_file
import resources.translations.cloud_backup_reason_uploads_not_enabled
import resources.translations.cloud_backup_reason_content_blocked
import resources.translations.cloud_download_reason_generic
import resources.translations.cloud_download_reason_content_blocked
import resources.translations.parrot_cloud_account_suspended
import kotlin.test.Test
import kotlin.test.assertEquals

class TransferFailureReasonTest {
    @Test
    fun `narrated edition rejection is not the generic message`() {
        assertEquals(
            StringRes.cloud_backup_reason_narrated_edition,
            transferFailureReasonRes(download = false, reason = "narrated_edition"),
        )
    }

    @Test
    fun `protected backup rejection shows the DRM message`() {
        assertEquals(
            StringRes.cloud_backup_reason_protected_file,
            transferFailureReasonRes(download = false, reason = "protected_file"),
        )
    }

    @Test
    fun `server upload gates get their own message`() {
        assertEquals(
            StringRes.cloud_backup_reason_uploads_not_enabled,
            transferFailureReasonRes(download = false, reason = "uploads_not_enabled"),
        )
        assertEquals(
            StringRes.cloud_backup_reason_file_too_large,
            transferFailureReasonRes(download = false, reason = "file_too_large"),
        )
    }

    @Test
    fun `backup suspension rejection explains restore and delete remain available`() {
        assertEquals(
            StringRes.cloud_backup_reason_backups_suspended,
            transferFailureReasonRes(download = false, reason = "backups_suspended"),
        )
    }

    @Test
    fun `suspended account backup shows the account suspension notice`() {
        assertEquals(
            StringRes.parrot_cloud_account_suspended,
            transferFailureReasonRes(download = false, reason = "cloud_account_suspended"),
        )
    }

    @Test
    fun `known and unknown reasons keep their existing mapping`() {
        assertEquals(
            StringRes.cloud_backup_reason_quota_exceeded,
            transferFailureReasonRes(download = false, reason = "quota_exceeded"),
        )
        assertEquals(
            StringRes.cloud_backup_reason_generic,
            transferFailureReasonRes(download = false, reason = "too_many_pending_uploads"),
        )
        assertEquals(
            StringRes.cloud_download_reason_generic,
            transferFailureReasonRes(download = true, reason = "uploads_not_enabled"),
        )
    }

    @Test
    fun `blocked upload and restore explain the report and review path`() {
        assertEquals(
            StringRes.cloud_backup_reason_content_blocked,
            transferFailureReasonRes(download = false, reason = "content_blocked"),
        )
        assertEquals(
            StringRes.cloud_download_reason_content_blocked,
            transferFailureReasonRes(download = true, reason = "content_blocked"),
        )
    }
}
