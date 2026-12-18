package com.retro99.base.ui.compose

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

class CssColorTest {

    @Test
    fun anArgbColourKeepsItsOwnAlpha() {
        assertEquals("rgba(16, 32, 48, 1.0)", 0xFF102030.toInt().argbToCss())
        assertEquals("rgba(255, 235, 59, 0.4)", 0x66FFEB3B.argbToCss())
    }

    @Test
    fun aComposeColourIsTheSameCss() {
        assertEquals(0x66FFEB3B.argbToCss(), Color(0x66FFEB3B).toCss())
    }
}
