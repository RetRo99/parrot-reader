package com.retro99.books.ui.list

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudBackupOfferedTest {
    @Test
    fun offeredOnlyWithAnActiveAccountUploadsAndBookStorageOn() {
        assertTrue(cloudBackupOffered(parrotActive = true, uploadsSupported = true, bookStorageEnabled = true))
    }

    @Test
    fun notOfferedWhileBookStorageIsOff() {
        assertFalse(cloudBackupOffered(parrotActive = true, uploadsSupported = true, bookStorageEnabled = false))
    }

    @Test
    fun notOfferedWithoutAnActiveAccountOrUploads() {
        assertFalse(cloudBackupOffered(parrotActive = false, uploadsSupported = true, bookStorageEnabled = true))
        assertFalse(cloudBackupOffered(parrotActive = true, uploadsSupported = false, bookStorageEnabled = true))
    }
}

class CloudBackupDefaultsTest {
    @Test
    fun `a fresh view state has book storage off and offers no cloud note`() {
        val state = BooksListViewState()
        kotlin.test.assertFalse(state.bookStorageEnabled)
        kotlin.test.assertFalse(state.showCloudBackupNote)
    }
}
