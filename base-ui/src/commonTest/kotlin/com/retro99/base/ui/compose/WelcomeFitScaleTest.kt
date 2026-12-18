package com.retro99.base.ui.compose

import kotlin.test.Test
import kotlin.test.assertEquals

/** The welcome picture in fit mode (QA-BUG-2888): the 48 dp the player pill needs is kept only when a player is wired. */
class WelcomeFitScaleTest {
    @Test
    fun `a sign-in welcome with no player keeps no pill space under the art`() {
        // Art area 250 dp tall: (250 - 6) / 316 of the drawing, not (250 - 6 - 48) / 316.
        assertEquals(244f / 316f, welcomeFitScale(panelHeight = 450f, areaHeight = 250f, withPlayer = false), 0.001f)
    }

    @Test
    fun `the start screen with a player keeps the whole pill touch box`() {
        assertEquals(196f / 316f, welcomeFitScale(panelHeight = 450f, areaHeight = 250f, withPlayer = true), 0.001f)
    }

    @Test
    fun `the panel height still caps the scale and the art never grows past full size`() {
        assertEquals(300f / 450f, welcomeFitScale(panelHeight = 300f, areaHeight = 900f, withPlayer = false), 0.001f)
        assertEquals(1f, welcomeFitScale(panelHeight = 900f, areaHeight = 900f, withPlayer = true), 0.001f)
    }
}
