package com.retro99.reader.ui.pen

import androidx.compose.runtime.saveable.SaverScope
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-2700 suspect 4b: pen mode swallows page taps while active, so only the pen button may turn it on. */
class PenModeStateTest {
    private fun roundTrip(mode: PenMode): PenMode {
        val saved = with(PenMode.Saver) { SaverScope { true }.save(mode) }!!
        return PenMode.Saver.restore(saved)!!
    }

    @Test
    fun `a new pen mode is off and so is one restored from a mode that was never turned on`() {
        assertFalse(PenMode().active)
        assertFalse(roundTrip(PenMode()).active)
    }

    @Test
    fun `a stylus seen or a tool picked does not turn pen mode on`() {
        val mode = PenMode()
        mode.stylusSeen = true
        mode.available = true
        mode.canUndo = true
        assertFalse(mode.active)
        assertFalse(roundTrip(mode).active)
        assertTrue(roundTrip(mode).stylusSeen)
    }

    @Test
    fun `pen mode stays on across a recreation only when it was on`() {
        val mode = PenMode().apply { active = true }
        assertTrue(roundTrip(mode).active)
        mode.active = false
        assertFalse(roundTrip(mode).active)
    }
}
