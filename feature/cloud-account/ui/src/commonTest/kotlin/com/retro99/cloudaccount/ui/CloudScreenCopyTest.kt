package com.retro99.cloudaccount.ui

import com.retro99.translations.StringRes
import resources.translations.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudScreenCopyTest {
    @Test
    fun withBookStorageOnTheScreenIsAsItWasBefore() {
        val phone = cloudScreenCopy(bookStorageEnabled = true, web = false)
        val web = cloudScreenCopy(bookStorageEnabled = true, web = true)

        assertEquals(StringRes.parrot_cloud_benefit_books, phone.booksBenefit)
        assertEquals(StringRes.parrot_cloud_benefit_storage, phone.storageBenefit)
        assertEquals(StringRes.parrot_cloud_syncs, phone.syncs)
        assertEquals(StringRes.parrot_cloud_sign_out_body, phone.signOutBody)
        assertEquals(StringRes.parrot_cloud_sign_out_body_web, web.signOutBody)
        assertEquals(StringRes.parrot_cloud_delete_message, phone.deleteMessage)
        assertEquals(StringRes.parrot_cloud_delete_message_web, web.deleteMessage)
        assertEquals(StringRes.cloud_account_tos_checkbox, phone.termsCheckbox)
        assertTrue(phone.showStorage)
        assertTrue(phone.showAutoBackup)
        assertTrue(phone.showAudioPendingKind)
    }

    @Test
    fun withBookStorageOffTheScreenIsASyncFeatureOnly() {
        val phone = cloudScreenCopy(bookStorageEnabled = false, web = false)
        val web = cloudScreenCopy(bookStorageEnabled = false, web = true)

        assertNull(phone.booksBenefit)
        assertNull(phone.storageBenefit)
        assertEquals(StringRes.parrot_cloud_syncs_sync_only, phone.syncs)
        assertEquals(StringRes.parrot_cloud_sign_out_body_sync_only, phone.signOutBody)
        assertEquals(StringRes.parrot_cloud_sign_out_body_sync_only_web, web.signOutBody)
        assertEquals(StringRes.parrot_cloud_delete_message_sync_only, phone.deleteMessage)
        assertEquals(StringRes.parrot_cloud_delete_message_sync_only_web, web.deleteMessage)
        assertEquals(StringRes.cloud_account_tos_checkbox_sync_only, phone.termsCheckbox)
        assertFalse(phone.showStorage)
        assertFalse(phone.showAutoBackup)
        assertFalse(phone.showAudioPendingKind)
    }
}
