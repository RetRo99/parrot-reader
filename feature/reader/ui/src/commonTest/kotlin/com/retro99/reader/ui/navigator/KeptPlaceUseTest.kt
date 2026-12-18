package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeptPlaceUseTest {
    @Test
    fun `QA-BUG-1207 - a plain Play uses the kept place once`() {
        val use = KeptPlaceUse()
        assertEquals("c1-2", use.take("c1-2"))
        use.deliberateStart() // the start began
        assertNull(use.take("c1-2"))
    }

    @Test
    fun `QA-BUG-1207 - a deliberate start lets the kept place go for the next Play`() {
        val use = KeptPlaceUse()
        use.deliberateStart()
        assertNull(use.take("c1-2"))
    }

    @Test
    fun `QA-BUG-1194 round 4 - a start that never began does not touch the kept place`() {
        val use = KeptPlaceUse() // the controller calls deliberateStart() only once playback really starts
        assertEquals("c1-2", use.take("c1-2"))
    }

    @Test
    fun `QA-BUG-1194 round 6 - speech beginning after an armed start lets the kept place go`() {
        val use = KeptPlaceUse()
        use.armStart()
        assertEquals("c1-2", use.take("c1-2")) // not yet: the engine has not said it began
        use.speechStarted()
        assertNull(use.take("c1-2"))
    }

    @Test
    fun `QA-BUG-1194 round 6 - a Stop before speech began keeps the kept place`() {
        val use = KeptPlaceUse()
        use.armStart()
        use.stopped()
        use.speechStarted() // a late event of the stopped start
        assertEquals("c1-2", use.take("c1-2"))
    }

    @Test
    fun `QA-BUG-1194 round 6 - a second start arms again after the first one began`() {
        val use = KeptPlaceUse()
        use.armStart()
        use.speechStarted()
        use.armStart()
        use.stopped()
        use.armStart()
        use.speechStarted()
        assertNull(use.take("c1-2"))
    }

    @Test
    fun `QA-BUG-1194 round 6 - a started event with nothing armed does nothing`() {
        val use = KeptPlaceUse()
        use.speechStarted() // a resume after a pause says start too
        assertEquals("c1-2", use.take("c1-2"))
    }

    @Test
    fun `QA-BUG-1194 round 7 - a start attempt that failed leaves nothing armed so a later start event keeps the place`() {
        val use = KeptPlaceUse()
        use.armStart()
        use.stopped() // the attempt ended without a start: an error, the start timeout or a given-up chapter
        use.speechStarted() // a later start from a path that does not arm (a skip, a restart, a resume)
        assertEquals("c1-2", use.take("c1-2"))
    }
}
