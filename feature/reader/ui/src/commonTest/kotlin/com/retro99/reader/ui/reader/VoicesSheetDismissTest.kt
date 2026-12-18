package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class VoicesSheetDismissTest {
    @Test fun `scrim and back on the better voices page return to voices`() {
        val calls = mutableListOf<String>()
        voicesSheetDismiss(true, { calls += "better" }, { calls += "listen" }, { calls += "close" })()
        assertEquals(listOf("better"), calls)
    }

    @Test fun `voices page back goes to the panel`() {
        val calls = mutableListOf<String>()
        voicesSheetDismiss(false, { calls += "better" }, { calls += "listen" }, { calls += "close" })()
        assertEquals(listOf("listen"), calls)
    }

    @Test fun `without a panel the voices page closes`() {
        val calls = mutableListOf<String>()
        voicesSheetDismiss(false, { calls += "better" }, null, { calls += "close" })()
        assertEquals(listOf("close"), calls)
    }
}
