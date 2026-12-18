package com.retro99.cloudaccount.ui

import com.retro99.base.ui.compose.EmberDayColors
import com.retro99.base.ui.compose.EmberEinkColors
import com.retro99.base.ui.compose.EmberNightColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** The storage card's Prepared audio button reads as tappable: Ember's soft fill, not the card's own white (F5). */
class PreparedAudioButtonFillTest {
    @Test
    fun `day and night use the soft fill which stands out from the card`() {
        for (colors in listOf(EmberDayColors, EmberNightColors)) {
            val fill = preparedAudioButtonFill(colors, isEink = false)
            assertEquals(colors.navActive, fill)
            assertNotEquals(colors.surface, fill)
        }
    }

    @Test
    fun `e-ink outlines the button instead of filling it`() {
        assertNull(preparedAudioButtonFill(EmberEinkColors, isEink = true))
    }
}
