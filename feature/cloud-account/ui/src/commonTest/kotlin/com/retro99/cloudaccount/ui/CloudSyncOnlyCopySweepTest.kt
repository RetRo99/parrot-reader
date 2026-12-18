package com.retro99.cloudaccount.ui

import com.retro99.sync.domain.SyncPhase
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import resources.translations.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The copy sweep: what is left on the Parrot Cloud screen, in sync errors and on the web bar while book storage is off. */
class CloudSyncOnlyCopySweepTest {
    @Test
    fun `with book storage on the account lines are as they were`() {
        val copy = cloudScreenCopy(bookStorageEnabled = true, web = false)

        assertEquals(StringRes.cloud_account_link_profile_description, copy.linkProfileDescription)
        assertEquals(StringRes.cloud_account_sync_not_enabled, copy.syncNotEnabled)
        assertTrue(copy.showBooksStay)
        assertTrue(copy.showBookPendingKind)
        assertTrue(copy.showKeptCopies)
        assertFalse(copy.fileProgressCountsChanges)
    }

    @Test
    fun `with book storage off the account lines name no books`() {
        val copy = cloudScreenCopy(bookStorageEnabled = false, web = false)

        assertEquals(StringRes.cloud_account_link_profile_description_sync_only, copy.linkProfileDescription)
        assertEquals(StringRes.cloud_account_sync_not_enabled_sync_only, copy.syncNotEnabled)
        assertTrue(copy.showBooksStay)
        assertFalse(copy.showBookPendingKind)
        assertFalse(copy.showKeptCopies)
        assertTrue(copy.fileProgressCountsChanges)
    }

    @Test
    fun `file phases count books with book storage on and changes with it off`() {
        val filePhases = listOf(SyncPhase.UPLOADING_FILES, SyncPhase.DOWNLOADING_FILES, SyncPhase.TRANSFERRING_FILES)
        filePhases.forEach { phase ->
            assertEquals(PluralRes.parrot_cloud_books_progress, syncProgressPlural(phase, bookStorageEnabled = true))
            assertEquals(PluralRes.parrot_cloud_changes_progress, syncProgressPlural(phase, bookStorageEnabled = false))
        }
        assertEquals(PluralRes.parrot_cloud_changes_progress, syncProgressPlural(SyncPhase.PULLING, bookStorageEnabled = true))
        assertEquals(PluralRes.parrot_cloud_changes_progress, syncProgressPlural(SyncPhase.PULLING, bookStorageEnabled = false))
    }

    @Test
    fun `a suspended account and a full account say nothing about books while book storage is off`() {
        listOf(true, false).forEach { web ->
            assertEquals(
                StringRes.parrot_cloud_account_suspended,
                syncErrorMessage("cloud_account_suspended", web, bookStorageEnabled = true),
            )
            assertEquals(
                StringRes.parrot_cloud_account_suspended_sync_only,
                syncErrorMessage("cloud_account_suspended", web, bookStorageEnabled = false),
            )
        }
        assertEquals(
            StringRes.parrot_cloud_sync_storage_limit,
            syncErrorMessage("cloud_account_storage_limit", web = false, bookStorageEnabled = true),
        )
        assertEquals(
            StringRes.parrot_cloud_sync_storage_limit_web,
            syncErrorMessage("cloud_account_storage_limit", web = true, bookStorageEnabled = true),
        )
        assertEquals(
            StringRes.parrot_cloud_sync_storage_limit_sync_only,
            syncErrorMessage("cloud_account_storage_limit", web = false, bookStorageEnabled = false),
        )
        assertEquals(
            StringRes.parrot_cloud_sync_storage_limit_sync_only_web,
            syncErrorMessage("cloud_account_storage_limit", web = true, bookStorageEnabled = false),
        )
    }

    @Test
    fun `a quota refusal says remove books with storage on and the sync limit with it off`() {
        val quota = "storage quota exceeded"
        assertEquals(StringRes.parrot_cloud_storage_almost_full, syncErrorMessage(quota, web = false, bookStorageEnabled = true))
        assertEquals(StringRes.parrot_cloud_sync_storage_limit_sync_only, syncErrorMessage(quota, web = false, bookStorageEnabled = false))
        assertEquals(StringRes.parrot_cloud_sync_storage_limit_sync_only_web, syncErrorMessage(quota, web = true, bookStorageEnabled = false))
    }

    @Test
    fun `other sync errors are the same either way`() {
        assertEquals(
            syncErrorMessage("request timed out", web = false, bookStorageEnabled = true),
            syncErrorMessage("request timed out", web = false, bookStorageEnabled = false),
        )
    }

    @Test
    fun `the web offline bar names Parrot Cloud books only with book storage on`() {
        assertEquals(StringRes.web_offline_text, webOfflineText(bookStorageEnabled = true))
        assertEquals(StringRes.web_offline_text_sync_only, webOfflineText(bookStorageEnabled = false))
    }
}
