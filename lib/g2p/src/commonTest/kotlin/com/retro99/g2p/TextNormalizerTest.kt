package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TextNormalizerTest {
    private fun words(token: String, currency: Char? = null) =
        TextNormalizer.number(token, currency)?.joinToString(" ") { it.word + if (it.plural) "+s" else "" }

    @Test
    fun numbers() {
        assertEquals("one million two hundred thirty four thousand five hundred sixty seven", words("1,234,567"))
        assertEquals("eighteen hundred eleven", words("1811"))
        assertEquals("two thousand five", words("2005"))
        assertEquals("nineteen hundred", words("1900"))
        assertEquals("twenty first", words("21st"))
        assertEquals("one hundredth", words("100th"))
        assertEquals("three point one four", words("3.14"))
        assertEquals("nineteen hundred ninety+s", words("1990s"))
        assertEquals("five dollar+s and fifty cent+s", words("5.50", '$'))
        assertEquals("one dollar", words("1", '$'))
        assertEquals("ninety nine cent+s", words("0.99", '$'))
        assertEquals("two pound+s and five pence", words("2.05", '£'))
        assertEquals("zero", words("0"))
    }

    @Test
    fun romanNumerals() {
        assertEquals(listOf("four"), TextNormalizer.roman("IV", "Chapter"))
        assertEquals(listOf("twelve"), TextNormalizer.roman("xii", "CHAPTER"))
        assertEquals(listOf("the", "eighth"), TextNormalizer.roman("VIII", "Henry"))
        assertNull(TextNormalizer.roman("I", "Then"))
        assertNull(TextNormalizer.roman("DC", "Washington"))
        assertNull(TextNormalizer.roman("Mix", "Chapter"))
    }

    @Test
    fun accentsAndAbbreviations() {
        assertEquals("cafe", TextNormalizer.stripAccents("café"))
        assertEquals("Zoe", TextNormalizer.stripAccents("Zoë"))
        assertEquals("Encyclopaedia", TextNormalizer.stripAccents("Encyclopædia"))
        assertEquals("saint", TextNormalizer.abbreviation("St", "Paul"))
        assertEquals("street", TextNormalizer.abbreviation("St", "in"))
        assertEquals("number", TextNormalizer.abbreviation("No", "5"))
        assertNull(TextNormalizer.abbreviation("No", "way"))
    }
}
