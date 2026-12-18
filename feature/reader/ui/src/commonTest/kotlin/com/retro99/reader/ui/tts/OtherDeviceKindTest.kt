package com.retro99.reader.ui.tts

import com.retro99.database.api.tts.PrepareActivityEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OtherDeviceKindTest {
    private fun row(device: String, kind: String?, book: String = "book") =
        PrepareActivityEntity(device, book, "local", "c1.xhtml", 1L, deviceKind = kind)

    @Test
    fun `the other devices' one word is the word`() {
        assertEquals("phone", otherDeviceKind(listOf(row("me", "tablet"), row("other", "phone")), "me"))
        assertEquals(
            "tablet",
            otherDeviceKind(listOf(row("a", "tablet"), row("a", "tablet", "book-2"), row("b", "tablet")), "me"),
        )
    }

    @Test
    fun `mixed - unknown or no other devices give no word`() {
        assertNull(otherDeviceKind(listOf(row("a", "phone"), row("b", "tablet")), "me"))
        assertNull(otherDeviceKind(listOf(row("a", "phone"), row("b", null)), "me"))
        assertNull(otherDeviceKind(listOf(row("a", "watch")), "me"))
        assertNull(otherDeviceKind(listOf(row("me", "phone")), "me"))
    }
}
