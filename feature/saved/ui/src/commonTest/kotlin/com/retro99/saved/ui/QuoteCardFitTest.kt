package com.retro99.saved.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class QuoteCardFitTest {

    private fun body(card: String) = card.removeSuffix("…")

    @Test
    fun `CJK text counts double and is cut at a whole character`() {
        val card = quoteCardText("你好".repeat(300))
        assertTrue(card.endsWith("…"), card.takeLast(5))
        assertEquals(200, body(card).length)
        assertTrue(quoteCardWeight(body(card)) <= QuoteCardFormat.Square.cutWeight)
    }

    @Test
    fun `a CJK cut never leaves a comma before the ellipsis`() {
        val card = quoteCardText("春眠不觉晓，处处闻啼鸟。".repeat(40))
        assertTrue(card.endsWith("…"))
        assertFalse(body(card).last() in "，。、；：", card.takeLast(4))
    }

    @Test
    fun `emoji are cut whole - never inside a surrogate pair`() {
        val card = quoteCardText("😀".repeat(300))
        assertEquals(200, body(card).length / 2, "emoji kept")
        assertEquals(0, body(card).length % 2)
        assertTrue(body(card).chunked(2).all { it == "😀" })
    }

    @Test
    fun `a joined emoji sequence is never cut in half`() {
        val family = "👨‍👩‍👧‍👦"
        val card = quoteCardText(family.repeat(300))
        val kept = body(card)
        assertTrue(card.endsWith("…"))
        assertFalse(kept.endsWith("‍"))
        assertEquals(kept.count { it == '‍' }, 3 * (kept.length / family.length))
        assertEquals(0, kept.length % family.length)
    }

    @Test
    fun `flags and skin tones stay in pairs`() {
        val flags = body(quoteCardText("🇸🇮".repeat(300)))
        assertEquals(0, flags.length % 4)
        val thumbs = body(quoteCardText("👍🏽".repeat(300)))
        assertEquals(0, thumbs.length % 4)
        assertTrue(thumbs.chunked(4).all { it == "👍🏽" })
    }

    @Test
    fun `combining marks stay with their letter`() {
        val kept = body(quoteCardText("é".repeat(500)))
        assertEquals(kept.count { it == 'e' }, kept.count { it == '́' })
        assertFalse(kept.startsWith("́"))
        assertTrue(kept.endsWith("́"))
    }

    @Test
    fun `Arabic and Hebrew are cut at a word and read right to left`() {
        val arabic = "الحياة قصيرة جدا فلا تضيعها في ما لا ينفع ".repeat(30)
        val cardAr = quoteCardText(arabic)
        assertTrue(cardAr.endsWith("…"))
        assertTrue(quoteCardIsRtl(cardAr))
        val keptAr = body(cardAr)
        assertTrue(arabic.normalizeSpaces().startsWith(keptAr))
        assertEquals(' ', arabic.normalizeSpaces()[keptAr.length])
        val hebrew = "אין דבר העומד בפני הרצון ".repeat(40)
        val cardHe = quoteCardText(hebrew)
        assertTrue(quoteCardIsRtl(cardHe))
        assertEquals(' ', hebrew.normalizeSpaces()[body(cardHe).length])
    }

    private fun String.normalizeSpaces() = replace(Regex("\\s+"), " ").trim()

    @Test
    fun `direction follows the first strong letter`() {
        assertFalse(quoteCardIsRtl("Hello שלום"))
        assertTrue(quoteCardIsRtl("“שלום” hello"))
        assertTrue(quoteCardIsRtl("123 مرحبا"))
        assertFalse(quoteCardIsRtl("1234 !?"))
        assertFalse(quoteCardIsRtl(""))
    }

    @Test
    fun `Story keeps more than Square and short quotes are untouched`() {
        val text = "word ".repeat(100)
        val square = quoteCardText(text, QuoteCardFormat.Square)
        val story = quoteCardText(text, QuoteCardFormat.Story)
        assertTrue(story.length > square.length)
        assertEquals(text.trim(), story)
        assertEquals("", quoteCardText(" \n\t "))
        assertEquals("Hi there", quoteCardText("Hi\n there"))
    }

    @Test
    fun `text at exactly the limit is not cut but one more weight is`() {
        assertEquals("a".repeat(400), quoteCardText("a".repeat(400)))
        assertEquals("你".repeat(200), quoteCardText("你".repeat(200)))
        assertTrue(quoteCardText("你".repeat(201)).endsWith("…"))
    }

    @Test
    fun `the type ceiling steps down with length and up for Story`() {
        val short = "It is a truth universally acknowledged."
        assertTrue(quoteCardMaxFont(short, QuoteCardFormat.Story) > quoteCardMaxFont(short, QuoteCardFormat.Square))
        val long = "a".repeat(300)
        assertTrue(quoteCardMaxFont(long, QuoteCardFormat.Square) < quoteCardMaxFont(short, QuoteCardFormat.Square))
        // CJK is wider: 100 characters weigh as 200.
        assertTrue(quoteCardMaxFont("你".repeat(100), QuoteCardFormat.Square) <= quoteCardMaxFont("a".repeat(200), QuoteCardFormat.Square))
    }

    @Test
    fun `the longest cut text still fits the box at the smallest type size`() {
        for (format in QuoteCardFormat.entries) {
            for (sample in listOf("a ".repeat(500), "你".repeat(500), "😀".repeat(500), "ب ".repeat(500))) {
                val card = quoteCardText(sample, format)
                val size = quoteCardMaxFont(card, format)
                assertTrue(size >= 9, "$format $size")
                assertTrue(estimatedLines(card, size) * size * 1.42 <= textBoxHeight(format), "$format ${card.take(3)} at $size")
            }
        }
    }

    // The model the type ceiling is chosen from: wide characters weigh two half-ems.
    private fun estimatedLines(text: String, size: Int): Int =
        kotlin.math.ceil(quoteCardWeight(text) * 0.5 * size / 248.0).toInt().coerceAtLeast(1)
    private fun textBoxHeight(format: QuoteCardFormat) = quoteCardHeightUnits(format) - 144.0

    @Test
    fun `each format exports at its own pixel size`() {
        assertEquals(1080 to 1080, QuoteCardFormat.Square.widthPx to QuoteCardFormat.Square.heightPx)
        assertEquals(1080 to 1920, QuoteCardFormat.Story.widthPx to QuoteCardFormat.Story.heightPx)
        assertEquals(300f, quoteCardHeightUnits(QuoteCardFormat.Square))
        assertEquals(533.3333f, quoteCardHeightUnits(QuoteCardFormat.Story), 0.001f)
    }

    private fun contrast(a: Color, b: Color): Float {
        val l1 = a.luminance(); val l2 = b.luminance()
        return (maxOf(l1, l2) + 0.05f) / (minOf(l1, l2) + 0.05f)
    }

    @Test
    fun `the cover ground reads with light ink whatever the cover colour`() {
        val ink = Color(0xFFF2E8DA)
        for (hue in 0 until 360 step 15) for (sat in listOf(0f, 0.4f, 1f)) for (light in listOf(0.1f, 0.5f, 0.95f)) {
            val ground = coverGround(Color.hsv(hue.toFloat(), sat, light))
            assertTrue(contrast(ink, ground) >= 7f, "hue $hue sat $sat v $light -> $ground ${contrast(ink, ground)}")
        }
        assertTrue(contrast(ink, coverGround(Color.White)) >= 7f)
        assertTrue(contrast(ink, coverGround(Color.Black)) >= 7f)
    }

    @Test
    fun `a cover that is red stays red - darkened not greyed`() {
        val ground = coverGround(Color(0xFFD02020))
        assertTrue(ground.red > ground.green * 2 && ground.red > ground.blue * 2, "$ground")
    }

    @Test
    fun `a book with no cover gets a stable ground of its own`() {
        assertEquals(titleGround("Pride and Prejudice"), titleGround("Pride and Prejudice"))
        assertNotEquals(titleGround("Pride and Prejudice"), titleGround("Dracula"))
        assertTrue(contrast(Color(0xFFF2E8DA), titleGround("")) >= 7f)
    }

    @Test
    fun `the card format starts at Square and is the one last chosen`() {
        val preferences = InMemoryPreferences()
        assertEquals(QuoteCardFormat.Square, preferences.lastQuoteCardFormat())
        preferences.rememberQuoteCardFormat(QuoteCardFormat.Story)
        assertEquals(QuoteCardFormat.Story, preferences.lastQuoteCardFormat())
        preferences.putString(PreferencesKey.QuoteCardFormat, "Wide")
        assertEquals(QuoteCardFormat.Square, preferences.lastQuoteCardFormat())
    }

    @Test
    fun `the clip keeps whole sentences up to 60 seconds`() {
        val plan = planClip(listOf(20_000, 20_000, 15_000, 10_000))
        assertEquals(3, plan.sentences)
        assertEquals(55_000, plan.totalMs)
        assertTrue(plan.droppedSome)
        assertFalse(plan.truncatedFirst)
    }

    @Test
    fun `a first sentence over the cap is cut at the cap`() {
        val plan = planClip(listOf(75_000, 3_000))
        assertEquals(1, plan.sentences)
        assertEquals(60_000, plan.totalMs)
        assertTrue(plan.truncatedFirst)
        assertTrue(plan.droppedSome)
    }

    @Test
    fun `a clip that fits is whole and exactly at the cap is allowed`() {
        assertEquals(ClipPlan(2, 8_000, truncatedFirst = false, droppedSome = false), planClip(listOf(3_000, 5_000)))
        assertEquals(ClipPlan(2, 60_000, truncatedFirst = false, droppedSome = false), planClip(listOf(30_000, 30_000)))
        assertEquals(ClipPlan(0, 0, truncatedFirst = false, droppedSome = false), planClip(emptyList()))
        assertEquals(ClipPlan(1, 2_000, truncatedFirst = false, droppedSome = false), planClip(listOf(0, 2_000)))
    }

    @Test
    fun `no plan is ever longer than the cap`() {
        val random = kotlin.random.Random(7)
        repeat(300) {
            val plan = planClip(List(random.nextInt(0, 12)) { random.nextLong(0, 90_000) })
            assertTrue(plan.totalMs <= QUOTE_CLIP_MAX_MS, "$plan")
        }
        assertTrue(planClip(listOf(10_000, 10_000), capMs = 15_000).totalMs <= 15_000)
    }
}
