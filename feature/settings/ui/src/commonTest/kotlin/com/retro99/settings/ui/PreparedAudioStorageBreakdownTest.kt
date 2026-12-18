package com.retro99.settings.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreparedAudioStorageBreakdownTest {
    @Test fun `zero reads 0 B like every other size in the app`() {
        val row = preparedAudioRowContent(0, 0)
        assertEquals(listOf("0 B", "0 B", "0 B"), listOf(row.total, row.manual, row.automatic))
        assertEquals("1 GB", row.limit)
        assertEquals("256 MB", row.automaticLimit)
        assertFalse(row.canDeleteAll)
    }

    @Test fun `manual-only storage has exact total and legends`() {
        val row = preparedAudioRowContent(304 * MIB, 0)
        assertEquals(listOf("304 MB", "304 MB", "0 B"), listOf(row.total, row.manual, row.automatic))
    }

    @Test fun `automatic-only storage has exact total and legends`() {
        val row = preparedAudioRowContent(0, 108 * MIB)
        assertEquals(listOf("108 MB", "0 B", "108 MB"), listOf(row.total, row.manual, row.automatic))
    }

    @Test fun `both origins remain visible when automatic storage is over budget`() {
        val row = preparedAudioRowContent(304 * MIB, 300 * MIB)
        assertEquals(listOf("604 MB", "304 MB", "300 MB"), listOf(row.total, row.manual, row.automatic))
        assertTrue(row.overAutomaticBudget)
    }

    @Test fun `labels count in the binary units the limits are set in`() {
        // 260,000,000 bytes is under the 256 MiB budget; in decimal MB it read "260 MB of 256 MB".
        val row = preparedAudioRowContent(0, 260_000_000)
        assertEquals("248 MB", row.automatic)
        assertFalse(row.overAutomaticBudget)
        assertEquals("1 GB", preparedAudioRowContent(1024 * MIB, 0).total)
        assertEquals("257 MB", preparedAudioRowContent(0, 257 * MIB).automatic)
        assertTrue(preparedAudioRowContent(0, 257 * MIB).overAutomaticBudget)
    }

    private companion object {
        const val MIB = 1024L * 1024
    }
}
