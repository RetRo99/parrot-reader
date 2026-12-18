package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertEquals

/** The plain-text number pass Supertonic gets (S1, S5 in the punctuation report). */
class SpellOutEnglishNumbersTest {
    private fun assertSpelled(expected: String, text: String) = assertEquals(expected, spellOutEnglishNumbers(text), "for '$text'")

    @Test
    fun `S1 cardinals decimals ordinals money and percent`() {
        assertSpelled("It cost four dollars and fifty cents, about twenty percent more than last year.", "It cost $4.50, about 20% more than last year.")
        assertSpelled("On the twenty first floor, five km away, it was thirty°C.", "On the 21st floor, 5 km away, it was 30°C.")
        assertSpelled("Pi is three point one four.", "Pi is 3.14.")
        assertSpelled("one thousand guests and one million two hundred thirty four thousand five hundred sixty seven ants", "1,000 guests and 1,234,567 ants")
        assertSpelled("two pounds and five pence, one dollar, three euros", "£2.05, $1, €3")
            }

    @Test
    fun `S1 years are read the num2words way`() {
        assertSpelled("eighteen eleven", "1811")
        assertSpelled("nineteen oh five", "1905")
        assertSpelled("twenty ten", "2010")
        assertSpelled("two thousand five", "2005")
        assertSpelled("nineteen hundred", "1900")
        assertSpelled("two thousand", "2000")
        assertSpelled("In the nineteen twenties, and again in ten sixty six and two thousand one.", "In the 1920s, and again in 1066 and 2001.")
        assertSpelled("the nineteen nineties and the nineteen hundreds", "the 1990s and the 1900s")
    }

    @Test
    fun `S1 clock times and ranges`() {
        assertSpelled("We met at three oh five p.m. and left at ten o'clock.", "We met at 3:05 p.m. and left at 10:00.")
        assertSpelled("three forty five", "3:45")
        assertSpelled("The war lasted from nineteen fourteen to nineteen eighteen.", "The war lasted from 1914–1918.")
        assertSpelled("See pages twelve to fifteen.", "See pages 12-15.")
        assertSpelled("Call five hundred fifty five one hundred twenty three four thousand five hundred sixty seven now.", "Call 555-123-4567 now.")
    }

    @Test
    fun `S5 fractions before the slash becomes a space`() {
        assertSpelled("one half cup, three quarters cup, two thirds cup, one fifth", "1/2 cup, 3/4 cup, 2/3 cup, 1/5")
        assertSpelled("open twenty four seven, nine eleven", "open 24/7, 9/11")
    }

    @Test
    fun `review 6a a bare four digit number is a year only from 1000 to 2099`() {
        assertSpelled("four thousand ninety six bytes", "4096 bytes")
        assertSpelled("nine thousand nine hundred ninety nine", "9999")
        assertSpelled("ten ninety nine", "1099")
        assertSpelled("nine hundred ninety nine", "999")
        assertSpelled("eleven hundred", "1100")
        assertSpelled("twenty ninety nine", "2099")
        assertSpelled("two thousand one hundred", "2100")
    }

    @Test
    fun `review 6b numbers that are not clean English numbers stay digits`() {
        for (text in listOf(
            "On 20.10.2026 we met.", "version 1.2.3.", "It cost 10.000.", "10.000.000 people", "1,2,3",
            "3,5 kg", "1,25 euro", "12,3456", "Ping 192.168.1.1 now.", "See example.com/2026 here.",
            "Mail bob2026@example.com today.", "Go to https://example.org/a/1/2 now.", "www.site.com/page/3",
        )) assertSpelled(text, text)
        assertSpelled("Pi is three point one four, and one thousand guests.", "Pi is 3.14, and 1,000 guests.")
    }

    @Test
    fun `review 2 the minus sign before a digit reads minus`() {
        assertSpelled("minus five degrees", "\u22125 degrees")
        assertSpelled("It fell to minus five.", "It fell to \u22125.")
        assertSpelled("eight minus three", "8\u22123")
    }

    @Test
    fun `numbers inside words and accents and text without digits are left alone`() {
        assertSpelled("mp3, 3D, COVID-nineteen, café, naïve", "mp3, 3D, COVID-19, café, naïve")
        assertSpelled("No digits here — none.", "No digits here — none.")
    }
}
