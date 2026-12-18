package com.retro99.server.parrotcloud

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ParrotCloudTransferCapabilitiesTest {
    @Test
    fun uploadsAreOnlyAllowedWhileBookStorageIsOn() {
        assertTrue(parrotCloudTransferCapabilities(uploadsAllowed = true).supportsUpload)
        assertFalse(parrotCloudTransferCapabilities(uploadsAllowed = false).supportsUpload)
    }
}
