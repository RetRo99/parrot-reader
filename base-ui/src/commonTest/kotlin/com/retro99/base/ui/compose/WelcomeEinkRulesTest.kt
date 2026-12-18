package com.retro99.base.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The welcome picture on E-ink keeps the 13sp floor and only black and white (QA-BUG-NEW-design-setup-start-1). */
class WelcomeEinkRulesTest {
    @Test
    fun `chip labels are 13sp on E-ink and stay compact elsewhere`() {
        assertEquals(13f, welcomeChipLabelSp(isEink = true))
        assertEquals(11.5f, welcomeChipLabelSp(isEink = false))
    }

    @Test
    fun `unplayed waveform bars are white on E-ink not grey`() {
        val accent = Color.Black
        val grey = Color.Gray
        val white = Color.White
        assertEquals(white, einkBarFill(played = false, isEink = true, accent, grey, white))
        assertEquals(accent, einkBarFill(played = true, isEink = true, accent, grey, white))
        assertEquals(grey, einkBarFill(played = false, isEink = false, accent, grey, white))
    }

    @Test
    fun `side by side only for a short wide window`() {
        assertTrue(welcomeSideBySide(780.dp, 360.dp, largeText = false))
        assertFalse(welcomeSideBySide(360.dp, 800.dp, largeText = false))
    }
}
