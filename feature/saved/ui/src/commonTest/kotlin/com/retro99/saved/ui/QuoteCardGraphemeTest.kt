package com.retro99.saved.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Writing systems whose one "letter" is several code points: the card never cuts or counts inside one. */
class QuoteCardGraphemeTest {

    private fun clusters(text: String) = quoteCardClusterCount(text)

    @Test
    fun `a keycap is one character`() {
        assertEquals(1, clusters("1️⃣"))
        assertEquals(2, clusters("1️⃣#️⃣"))
    }

    @Test
    fun `Hangul jamo that make one syllable are one character`() {
        assertEquals(1, clusters("한")) // ᄒ ᅡ ᆫ = 한
        assertEquals(1, clusters("가")) // ᄀ ᅡ = 가
        assertEquals(2, clusters("한글")) // 한 글
        assertEquals(1, clusters("한ᆫ")) // a composed syllable with a trailing jamo
    }

    @Test
    fun `a Devanagari conjunct is one character`() {
        assertEquals(1, clusters("क्ष")) // क्ष
        assertEquals(1, clusters("क्षि")) // क्षि: with a vowel sign
        assertEquals(2, clusters("नम")) // नम: two letters stay two
    }

    @Test
    fun `Thai vowel and tone marks stay with their consonant`() {
        assertEquals(1, clusters("กิ")) // กิ
        assertEquals(1, clusters("ก๊ำ")) // ก๊ำ
    }

    @Test
    fun `a Thai greeting counts its letters not its marks`() {
        assertEquals(4, clusters("สวัสดี")) // สวัสดี = ส วั ส ดี
    }

    @Test
    fun `a ZWJ family and a flag are one character each`() {
        assertEquals(1, clusters("👨‍👩‍👧‍👦"))
        assertEquals(1, clusters("🇸🇮"))
        assertEquals(2, clusters("🇸🇮🇩🇪"))
    }

    @Test
    fun `a cut never lands inside any of them`() {
        val parts = listOf("1️⃣", "한", "क्षि", "กิ", "👨‍👩‍👧", "🇸🇮")
        for (part in parts) {
            val card = quoteCardText(part.repeat(400))
            val kept = card.removeSuffix("…")
            assertTrue(kept.isNotEmpty() && kept.length % part.length == 0, "cut inside $part: ${kept.length}")
            assertEquals(kept.length / part.length, clusters(kept))
        }
    }
}
