package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Plan 3.3: a pack download needs the pack's size plus 64 MB free before it starts. */
class PackFreeSpaceTest {

    private val pack = 162_000_000L
    private val needed = pack + TtsModelStore.DISK_MARGIN_BYTES

    @Test
    fun `less than the pack and the headroom is refused with the bytes needed`() {
        assertEquals(needed, freeBytesNeededFor(pack, availableBytes = needed - 1))
    }

    @Test
    fun `exactly the pack and the headroom is enough`() {
        assertNull(freeBytesNeededFor(pack, availableBytes = needed))
    }

    @Test
    fun `an unknown pack size never refuses`() {
        assertNull(freeBytesNeededFor(null, availableBytes = 0L))
    }
}
