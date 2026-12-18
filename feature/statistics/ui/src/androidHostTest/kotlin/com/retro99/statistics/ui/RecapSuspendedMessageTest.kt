package com.retro99.statistics.ui

import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import resources.translations.*

/** The copy sweep: a suspended account's recap line names no books in Parrot Cloud while book storage is off. */
class RecapSuspendedMessageTest {
    @Test
    fun `a suspended account says what it said before with book storage on`() {
        assertEquals(StringRes.parrot_cloud_account_suspended, recapSuspendedMessage(bookStorageEnabled = true))
    }

    @Test
    fun `a suspended account says nothing about books in Parrot Cloud with book storage off`() {
        assertEquals(StringRes.parrot_cloud_account_suspended_sync_only, recapSuspendedMessage(bookStorageEnabled = false))
    }
}
