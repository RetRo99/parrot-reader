package com.retro99.reader.ui.reader.saved

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class XRayStripHeightTest {
    @Test
    fun `a tall screen gives the strip its full height`() {
        assertEquals(260f, xrayStripMaxHeightDp(900f))
    }

    @Test
    fun `a small screen shrinks the strip so the buttons stay on screen`() {
        val height = xrayStripMaxHeightDp(480f)
        assertTrue(height < 260f, "strip stays $height dp on a 480 dp screen")
        assertTrue(height + 300f <= 480f, "strip $height dp plus the buttons must fit in 480 dp")
    }

    @Test
    fun `the strip never shrinks below a few lines`() {
        assertEquals(80f, xrayStripMaxHeightDp(100f))
    }
}
