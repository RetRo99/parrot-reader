package com.retro99.base.ui.compose

import kotlin.test.Test
import kotlin.test.assertEquals

class SettingStatusSubtitleTest {
    @Test
    fun `status comes first in words`() {
        assertEquals("Not connected · Share your reading status", settingStatusSubtitle("Not connected", "Share your reading status"))
    }
}
