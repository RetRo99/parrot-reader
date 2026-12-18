package com.retro99.settings.ui

import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class HsvOfTest {
    private fun assertRoundTrip(h: Float, s: Float, v: Float) {
        val (h2, s2, v2) = hsvOf(Color.hsv(h, s, v))
        assertTrue(abs(h - h2) < 1f && abs(s - s2) < 0.01f && abs(v - v2) < 0.01f, "$h $s $v -> $h2 $s2 $v2")
    }

    @Test fun roundTripsThroughComposeHsv() {
        listOf(0f, 45f, 120f, 210f, 300f, 359f).forEach { assertRoundTrip(it, 0.6f, 0.9f) }
        assertRoundTrip(30f, 1f, 1f)
    }

    @Test fun greyHasNoHueOrSaturation() {
        val (h, s, v) = hsvOf(Color(0xFF808080))
        assertTrue(h == 0f && s == 0f && abs(v - 0.5f) < 0.01f)
    }
}
