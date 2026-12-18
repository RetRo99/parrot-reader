package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FixedSpreadResourceTest {
    @Test
    fun `single page in view is not a spread`() = assertFalse(isFixedSpreadResource(1, true))

    @Test
    fun `two in view and the href facing is a spread resource`() = assertTrue(isFixedSpreadResource(2, true))

    @Test
    fun `two in view and the href not facing is not`() = assertFalse(isFixedSpreadResource(2, false))

    @Test
    fun `reflowable book is never a spread`() = assertFalse(isFixedSpreadResource(1, false))

    @Test
    fun `unknown facing is not a spread`() = assertFalse(isFixedSpreadResource(2, null))
}
