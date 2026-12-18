package com.retro99.base.ownvoice

import kotlin.test.Test
import kotlin.test.assertEquals

class OwnVoiceTextTest {
    @Test
    fun `text is split after sentence ends`() =
        assertEquals(listOf("One two three four.", "Five six seven eight!", "Nine ten eleven twelve?"), splitSentences("One two three four. Five six seven eight! Nine ten eleven twelve?"))

    @Test
    fun `an abbreviation point without a following capital does not split`() =
        assertEquals(1, splitSentences("It cost 3.5 dollars at the shop today.").size)

    @Test
    fun `blank text has no sentences`() = assertEquals(emptyList(), splitSentences("   "))

    @Test
    fun `a short sentence is merged with the next one`() =
        assertEquals(listOf("Yes. The river was cold and wide."), mergeShortSentences(listOf("Yes.", "The river was cold and wide.")))

    @Test
    fun `long sentences stay as they are`() {
        val sentences = listOf("The river was cold and wide.", "Nobody crossed it in winter.")
        assertEquals(sentences, mergeShortSentences(sentences))
    }

    @Test
    fun `a short last sentence joins the one before`() =
        assertEquals(listOf("The river was cold and wide. No."), mergeShortSentences(listOf("The river was cold and wide.", "No.")))

    @Test
    fun `several short sentences in a row merge until long enough`() =
        assertEquals(listOf("Oh. No. Not now. Please wait here."), mergeShortSentences(listOf("Oh.", "No.", "Not now.", "Please wait here.")))

    @Test
    fun `a lone short sentence is returned as it is`() = assertEquals(listOf("Yes."), mergeShortSentences(listOf("Yes.")))

    @Test
    fun `no sentences give no units`() = assertEquals(emptyList(), mergeShortSentences(emptyList()))

    @Test
    fun `exactly the minimum word count is not merged`() =
        assertEquals(listOf("One two three four.", "Five six seven eight."), mergeShortSentences(listOf("One two three four.", "Five six seven eight.")))
}

class OwnVoiceRunawayTest {
    @Test
    fun `a 71 character sentence cannot make 43 seconds of audio`() = kotlin.test.assertTrue(ownVoiceMaxAudioMs(71) < 43_360)

    @Test
    fun `a normal sentence keeps room for slow reading`() = kotlin.test.assertTrue(ownVoiceMaxAudioMs(116) > 6_800 * 2)

    @Test
    fun `even an empty text gets a second`() = assertEquals(1_000L, ownVoiceMaxAudioMs(0))

    @Test
    fun `a two character heading like IX gets about a second not 40`() = kotlin.test.assertTrue(ownVoiceMaxAudioMs(2) in 1_000L..2_000L)

    @Test
    fun `a closing quote after the last point is not left for the engine`() =
        assertEquals("They have at least that advantage.", ownVoiceEngineText("They have at least that advantage.\""))

    @Test
    fun `double quotes inside the unit go too`() =
        assertEquals("Removed! cried Bingley. It must not be thought of.", ownVoiceEngineText("\"Removed!\" cried Bingley. \"It must not be thought of."))

    @Test
    fun `a heading without punctuation gets a full stop`() = assertEquals("IX.", ownVoiceEngineText("IX"))

    @Test
    fun `an ellipsis or a doubled mark at the end becomes one mark`() {
        assertEquals("I think.", ownVoiceEngineText("I think..."))
        assertEquals("Is that so?", ownVoiceEngineText("Is that so?!"))
        assertEquals("He left.", ownVoiceEngineText("(He left.)"))
        assertEquals("The girls.", ownVoiceEngineText("The girls' "))
        assertEquals("I think.", ownVoiceEngineText("I think;"))
    }

    @Test
    fun `a unit with no letter or digit is not spoken`() {
        assertEquals(null, ownVoiceEngineText("* * *"))
        assertEquals(null, ownVoiceEngineText("\"...\""))
    }

    @Test
    fun `a text whose units are all skipped has nothing to speak and is silence not an error`() {
        assertEquals(emptyList(), ownVoiceSpokenUnits(listOf("* * *", "...")))
        assertEquals(listOf("Hello there."), ownVoiceSpokenUnits(listOf("* * *", "Hello there")))
    }

    @Test
    fun `an apostrophe inside a word stays`() = assertEquals("It's Jane's.", ownVoiceEngineText("It's Jane's."))

    @Test
    fun `a title is not split from its name`() =
        assertEquals(
            listOf("You have a sweet room here, Mr. Bingley.", "Mrs. Bennet was profuse in her thanks."),
            splitSentences("You have a sweet room here, Mr. Bingley. Mrs. Bennet was profuse in her thanks."),
        )

    @Test
    fun `a word that only ends like a title still splits`() =
        assertEquals(2, splitSentences("He walked to the farm. Then he slept there.").size)

    @Test
    fun `the frame limit is the audio cap in 80 ms frames`() {
        assertEquals(16, ownVoiceMaxFrames(2))
        assertEquals(175, ownVoiceMaxFrames(100))
    }

    @Test
    fun `the limit grows with the text`() = kotlin.test.assertTrue(ownVoiceMaxAudioMs(200) > ownVoiceMaxAudioMs(100))
}

class OwnVoiceCapCharsTest {
    @Test
    fun `plain text counts its own characters`() = assertEquals("Hello there my friend.".length, ownVoiceCapChars("Hello there my friend."))

    @Test
    fun `a year counts as the words it is read as`() = kotlin.test.assertTrue(ownVoiceCapChars("1984.") >= 20, "1984. is nineteen eighty-four")

    @Test
    fun `a Roman numeral heading counts as the number it is read as`() {
        kotlin.test.assertTrue(ownVoiceCapChars("XVIII.") >= 9, "XVIII. is eighteen")
        kotlin.test.assertTrue(ownVoiceCapChars("IX.") >= 8)
    }

    @Test
    fun `the cap for a year is long enough for the spoken year`() = kotlin.test.assertTrue(ownVoiceMaxAudioMs(ownVoiceCapChars("1984.")) >= 3_000L)

    @Test
    fun `the pronoun I and a capital A are not numerals`() {
        assertEquals("I went home.".length, ownVoiceCapChars("I went home."))
        assertEquals("A man came.".length, ownVoiceCapChars("A man came."))
    }

    @Test
    fun `digits inside a sentence widen the cap and ordinary words do not`() {
        val plain = "In the year he was born."
        val dated = "In 1984 he was born."
        kotlin.test.assertTrue(ownVoiceCapChars(dated) > dated.length)
        assertEquals(plain.length, ownVoiceCapChars(plain))
    }

    @Test
    fun `an empty text has nothing to say`() = assertEquals(0, ownVoiceCapChars(""))
}


/**
 * QA-BUG-0658: the model says a text of a few words with the wrong words (measured with a speech recognizer, docs/fix-0658-report.txt).
 * Padding, extra flow steps, a lead-in comma and a longer or shorter tail made it no better or worse; sampling at a low temperature
 * took 1 to 3 word sentences from 91.0% to 95.4% word accuracy (a modest gain; exact sentences 257 to 272 of 288), so those (and only those) are sampled that way.
 */
class OwnVoiceShortInputTest {
    private fun temperature(unit: String) = ownVoiceEngineExtra(unit, ownVoiceCapChars(unit))["temperature"]

    @Test
    fun `a unit under four words is sampled at the low temperature`() {
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, temperature("Yes."))
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, temperature("Chapter one."))
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, temperature("Good morning, everyone."))
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, temperature("IX."))
    }

    @Test
    fun `a unit of four words or more keeps the engine default`() {
        assertEquals(null, temperature("One two three four."))
        assertEquals(null, temperature("The river was cold and wide."))
        assertEquals(null, temperature("It is not so."))
    }

    @Test
    fun `the limit that stops a run-on is still given for every unit`() {
        listOf("Yes.", "The river was cold and wide.").forEach { unit ->
            assertEquals(ownVoiceMaxFrames(ownVoiceCapChars(unit)).toString(), ownVoiceEngineExtra(unit, ownVoiceCapChars(unit))["max_frames"], unit)
        }
    }

    @Test
    fun `the low temperature is a positive number the engine can use`() {
        val value = OWN_VOICE_SHORT_TEMPERATURE.toFloat()
        kotlin.test.assertTrue(value > 0f && value < 0.7f, "the engine's own default is 0.7, and it takes the square root as a standard deviation")
    }

    @Test
    fun `words are whitespace tokens so punctuation and digits do not add any`() {
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, temperature("Yes."))
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, temperature("1984."))
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, temperature("Well, well, well."))
        assertEquals(null, temperature("Well, well, well, well."))
    }

    @Test
    fun `a string with no spaces is one word whatever its script`() {
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, temperature("\u4F60\u597D\u4E16\u754C\u3002"))
    }

    @Test
    fun `one long token keeps the low temperature and its own frame limit`() {
        val long = "Supercalifragilisticexpialidocious".repeat(4) + "."
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, temperature(long))
        assertEquals(ownVoiceMaxFrames(ownVoiceCapChars(long)).toString(), ownVoiceEngineExtra(long, ownVoiceCapChars(long))["max_frames"])
    }
}
