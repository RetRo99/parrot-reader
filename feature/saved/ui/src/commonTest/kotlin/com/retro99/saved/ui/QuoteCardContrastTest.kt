package com.retro99.saved.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

/** The card goes to other people, so its words must read on its ground whatever the app's theme: WCAG AA, 4.5 to 1. */
class QuoteCardContrastTest {

    private fun ratio(a: Color, b: Color): Float {
        val x = a.compositeOver(b).luminance() + 0.05f
        val y = b.luminance() + 0.05f
        return if (x > y) x / y else y / x
    }

    private fun check(name: String, style: QuoteCardStyle, ground: Color) {
        for ((role, color) in listOf("main" to style.ink, "meta" to style.ink2, "mark" to style.mark)) {
            val found = ratio(color, ground)
            assertTrue(found >= 4.5f, "$name $role is $found to 1 on its ground")
        }
    }

    @Test
    fun `Paper Night and Ember text reads on its ground`() {
        for (style in listOf(QuoteCardStyle.Paper, QuoteCardStyle.Night, QuoteCardStyle.Ember)) check(style.name, style, style.ground)
    }

    @Test
    fun `Cover text reads on the ground of any cover colour`() {
        val covers = (0 until 20).map { Color.hsv(it * 18f, if (it % 3 == 0) 0.2f else 0.9f, if (it % 2 == 0) 0.95f else 0.5f) } +
            listOf(Color.White, Color.Black, Color(0xFFFFFF00), Color(0xFFF0F0F0))
        for (cover in covers) check("Cover of $cover", QuoteCardStyle.Cover, coverGround(cover))
    }

    @Test
    fun `Cover text reads on the ground a book without a cover gets`() {
        for (title in listOf("", "A", "Pride and Prejudice", "Moby-Dick", "Ulysses", "Dune", "Emma", "Kim", "It")) {
            check("Cover of \"$title\"", QuoteCardStyle.Cover, titleGround(title))
        }
    }
}
