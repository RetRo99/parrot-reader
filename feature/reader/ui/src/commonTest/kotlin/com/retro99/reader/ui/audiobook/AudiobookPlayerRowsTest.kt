package com.retro99.reader.ui.audiobook

import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-2324: the speed chip reads 1.0x like the board, not 1x. */
class AudiobookPlayerRowsTest {
    @Test fun wholeSpeedsKeepOneDecimal() {
        assertEquals("1.0x", speedChipLabel(1.0f))
        assertEquals("2.0x", speedChipLabel(2.0f))
    }

    @Test fun otherSpeedsKeepTheirDecimals() {
        assertEquals("0.75x", speedChipLabel(0.75f))
        assertEquals("1.25x", speedChipLabel(1.25f))
        assertEquals("1.5x", speedChipLabel(1.5f))
    }
}
