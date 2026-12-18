package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The English clean-up Supertonic's text gets before the model (S1-S6 in the punctuation
 * report, docs/manual-qa-evidence/2026-10-20/tts-punctuation), and that it runs once per
 * synthesis, for English only.
 */
class SupertonicEnglishTextTest {
    /** What reaches the character ids for one short English sentence. */
    private fun spoken(text: String) = preprocessSupertonicText(supertonicEnglishText(text))

    private fun assertSpoken(expected: String, text: String) = assertEquals(expected, spoken(text), "for '$text'")

    @Test
    fun `S2 a long dash becomes a comma pause and a dash at the end an ellipsis`() {
        assertSpoken("I was going to tell you, but you already know.", "I was going to tell you—but you already know.")
        assertSpoken("The house, old, grey, half-ruined, stood alone on the hill.", "The house—old, grey, half-ruined—stood alone on the hill.")
        assertSpoken("He waited, nothing happened.", "He waited -- nothing happened.")
        assertSpoken("He waited, nothing happened.", "He waited - nothing happened.")
        assertSpoken("He waited, nothing happened.", "He waited – nothing happened.")
        assertSpoken("He waited, nothing happened.", "He waited, — nothing happened.")
        assertSpoken("I was...", "I was—")
        assertSpoken("\"I was...\" she said.", "\"I was—\" she said.")
        assertSpoken("\"I was...\" she said.", "“I was—” she said.")
        assertSpoken("Yes, he said.", "—Yes, he said.")
    }

    @Test
    fun `S2 real hyphens stay hyphens`() {
        assertSpoken("A well-known, twenty-five-year-old actor.", "A well-known, twenty-five-year-old actor.")
        assertSpoken("Paris-London.", "Paris-London")
        assertSpoken("well-known.", "well\u2010known")
        assertSpoken("non-stop.", "non\u2011stop")
    }

    @Test
    fun `review 4 an unspaced en dash between letters is a long dash`() {
        assertSpoken("Paris, London.", "Paris–London")
        assertSpoken("A mother, daughter talk.", "A mother–daughter talk.")
        assertSpoken("A B-fifty two.", "A B–52.")
    }

    @Test
    fun `review 5 a run of hyphens is one long dash and a dash before a full stop trails off`() {
        assertSpoken("He waited, nothing happened.", "He waited --- nothing happened.")
        assertSpoken("word, word.", "word---word")
        assertSpoken("word, word.", "word----word")
        assertSpoken("I was... Then he left.", "I was—. Then he left.")
        assertSpoken("I was...", "I was—.")
    }

    @Test
    fun `review 2a a dash after a closing straight quote or before an opening one is a pause`() {
        assertSpoken("\"Stop!\", he cried.", "\"Stop!\"—he cried.")
        assertSpoken("\"I can't\", she paused.", "\"I can't\" — she paused.")
        assertSpoken("He shouted, \"Run!\"", "He shouted—\"Run!\"")
        assertSpoken("He shouted, \"Run!\"", "He shouted — \"Run!\"")
        assertSpoken("\"Yes,\" he said.", "\"—Yes,\" he said.")
        assertSpoken("She said \"Yes,\" and left.", "She said \"—Yes,\" and left.")
    }

    @Test
    fun `S3 invisible characters go and odd marks map to ones the model knows`() {
        assertSpoken("It was a softhyphenated word.", "It was a soft\u00ADhyphen\u00ADated word.")
        assertSpoken("zerowidth.", "zero\u200Bwidth\u200C\u200D\u2060\uFEFF")
        assertSpoken("\"Hallo\"", "„Hallo“")
        // Checked before preprocessSupertonicText, which glues a space before ' to the word before.
        assertEquals("'so' 'Hi‘", supertonicEnglishText("‹so› ‚Hi‘"))
        assertSpoken("a'b\"c.", "a′b″c")
        assertSpoken("word, word.", "word⸺word")
        assertSpoken("word, word.", "word―word")
        assertSpoken("a-b.", "a‒b")
        assertSpoken("Sun and rain.", "Sun ☀ and ✂ rain")
    }

    @Test
    fun `S4 dotted short forms and abbreviations`() {
        assertSpoken("Fruit, for example apples.", "Fruit, e.g. apples.")
        assertSpoken("Fruit, for example, apples.", "Fruit, e.g., apples.")
        assertSpoken("For example this.", "E.g. this.")
        assertSpoken("The capital, that is, Paris.", "The capital, i.e., Paris.")
        assertSpoken("The capital, that is Paris.", "The capital, i.e. Paris.")
        assertSpoken("They sold fruit, nuts, et cetera. Then they left.", "They sold fruit, nuts, etc. Then they left.")
        assertSpoken("Nuts, et cetera, and more.", "Nuts, etc., and more.")
        assertSpoken("Nuts, et cetera.", "Nuts, etc.")
        assertSpoken("Cats versus dogs.", "Cats vs. dogs.")
        assertSpoken("Take the number five bus.", "Take the No. 5 bus.")
        assertSpoken("No. Never. Not once.", "No. Never. Not once.")
        assertSpoken("Mr. and Mrs. Smith met Dr. Jones on Saint James Street.", "Mr. and Mrs. Smith met Dr. Jones on St. James Street.")
        assertSpoken("He lives on Baker Street in London.", "He lives on Baker St. in London.")
        assertSpoken("He lives on Baker Street.", "He lives on Baker St.")
        // The same list Kokoro speaks (lib/g2p expandEnglishAbbreviations).
        assertSpoken("The lecture by Professor Grant began at four p.m. in the hall.", "The lecture by Prof. Grant began at four p.m. in the hall.")
        assertSpoken("Captain Smith climbed Mount Snowdon.", "Capt. Smith climbed Mt. Snowdon.")
    }

    @Test
    fun `S1 and S5 numbers fractions and times are spelled with accents kept`() {
        assertSpoken("We met at three oh five p.m. and left at ten o'clock.", "We met at 3:05 p.m. and left at 10:00.")
        assertSpoken("The war lasted from nineteen fourteen to nineteen eighteen.", "The war lasted from 1914–1918.")
        assertSpoken("See pages twelve to fifteen.", "See pages 12–15.")
        assertSpoken("It cost four dollars and fifty cents, about twenty percent more.", "It cost $4.50, about 20% more.")
        assertSpoken("Café eighteen eleven naïve.", "Café 1811 naïve")
        assertSpoken("Add one half cup, three quarters cup, open twenty four seven.", "Add 1/2 cup, 3/4 cup, open 24/7.")
        assertSpoken("Read and or skim it.", "Read and/or skim it.")
    }

    @Test
    fun `sentences with none of these cases reach the model as before`() {
        for (text in UNCHANGED) assertEquals(preprocessSupertonicText(text), spoken(text), "for '$text'")
    }

    @Test
    fun `S6 a long sentence cut at a dash ends its first piece with a comma`() {
        val engine = FakeSupertonic()
        val head = "a".repeat(296)
        engine.tts.generate("$head — and then the rest of the sentence follows.", 0, 1f, steps = 1)

        assertEquals(listOf("<en>$head,</en>", "<en>and then the rest of the sentence follows.</en>"), engine.texts())
    }

    @Test
    fun `the English clean-up runs for English only and once per synthesis`() {
        val english = FakeSupertonic()
        english.tts.generate("It is 3:05—yes.", 0, 1f, steps = 1)
        assertEquals(listOf("<en>It is three oh five, yes.</en>"), english.texts())

        val french = FakeSupertonic()
        french.tts.generate("Il est 3:05—oui.", 0, 1f, steps = 1, language = "fr")
        assertEquals(listOf("<fr>Il est 3:05-oui.</fr>"), french.texts())
    }

    @Test
    fun `S3 characters the model does not know never reach it`() {
        val engine = FakeSupertonic(unknown = setOf('x', '\u00AD'))
        engine.tts.generate("axb", 0, 1f, steps = 1, language = "de")
        assertEquals(listOf("<de>ab.</de>"), engine.texts())
    }

    private companion object {
        val UNCHANGED = listOf(
            "She bought apples, pears, and, after some thought, a melon.",
            "Well... I suppose so.",
            "And then … nothing.",
            "The letter (which arrived late) changed everything.",
            "\"Come here,\" she said, \"and sit down.\"",
            "\"Are you coming?\" he asked.",
            "\"He told me, 'Never again,'\" she whispered.",
            "J. R. R. Tolkien wrote it.",
            "Chapter IV. Henry VIII ruled England. I said no.",
            "He had one rule: never lie; everything else could wait.",
            "No. Never. Not once.",
            "You did what?!",
            "Mr. Darcy walked three miles to Pemberley.",
        )
    }
}
