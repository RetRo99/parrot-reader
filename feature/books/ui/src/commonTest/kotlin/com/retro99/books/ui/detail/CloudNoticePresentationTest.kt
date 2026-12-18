package com.retro99.books.ui.detail

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CloudNoticePresentationTest {
    @Test
    fun noticeExplainsWhetherThisDeviceStillHasACopy() {
        assertNotEquals(cloudContentNoticeMessageRes(true), cloudContentNoticeMessageRes(false))
    }

    @Test
    fun blockedCloudFileIsNotPresentedAsBackedUp() {
        assertFalse(hasAvailableCloudCopy(listOf("Deleting")))
        assertFalse(hasAvailableCloudCopy(listOf("None")))
        assertTrue(hasAvailableCloudCopy(listOf("Available")))
    }
}
