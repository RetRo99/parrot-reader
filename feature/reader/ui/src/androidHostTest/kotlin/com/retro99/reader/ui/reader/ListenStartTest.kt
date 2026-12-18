package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.AudioController
import com.retro99.reader.ui.navigator.TtsController
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals

/** Round 8, item 2: a start the hidden reader makes (any of them) is asked for under its Listen request's owner. */
class ListenStartTest {
    @Test
    fun `a start of the device voice runs under the owner it was asked for`() {
        val owners = mutableListOf<Long?>()
        val controller = mockk<TtsController>(relaxed = true)
        every { controller.startingFor<Unit>(any(), any()) } answers {
            owners += firstArg<Long?>()
            secondArg<() -> Unit>().invoke()
        }
        var started = 0
        startingAs(controller, owner = 7L) { started++ }
        startingAs(controller, owner = null) { started++ }
        assertEquals(listOf<Long?>(7L, null), owners, "the starts ran under owners $owners")
        assertEquals(2, started)
    }

    @Test
    fun `a start of narration runs under the owner it was asked for`() {
        val owners = mutableListOf<Long?>()
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.startingFor<Unit>(any(), any()) } answers {
            owners += firstArg<Long?>()
            secondArg<() -> Unit>().invoke()
        }
        startingAs(controller, owner = 7L) { }
        assertEquals(listOf<Long?>(7L), owners, "the narration start ran under owners $owners")
    }

    @Test
    fun `a controller that is not the device voice just starts`() {
        var started = 0
        startingAs(controller = Any(), owner = 7L) { started++ }
        startingAs(controller = null, owner = 7L) { started++ }
        assertEquals(2, started)
    }
}
