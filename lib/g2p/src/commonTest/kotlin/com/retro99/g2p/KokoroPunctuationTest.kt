package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Dashes, ranges, minus signs, times, abbreviations and dropped symbols, from the punctuation
 * report's regression sentences (docs/manual-qa-evidence/2026-10-20/tts-punctuation). Most
 * cases compare with the same sentence written out, so they pin the words and the pauses, not
 * the lexicon's phonemes.
 */
class KokoroPunctuationTest {
    private fun ps(text: String) = TestData.us.phonemize(text)

    private fun assertReadsAs(written: String, text: String) = assertEquals(ps(written), ps(text), "for '$text'")

    @Test
    fun `K2 an unspaced hyphen between a letter or digit joins with no pause`() {
        assertReadsAs("The 2 year-old B 52 pilot had COVID 19.", "The 2-year-old B-52 pilot had COVID-19.")
    }

    @Test
    fun `review 4 an unspaced en dash between letters still pauses and only the hyphen joins`() {
        assertTrue("—" in ps("Paris–London"), ps("Paris–London"))
        assertTrue("—" in ps("a mother–daughter talk"), ps("a mother–daughter talk"))
    }

    @Test
    fun `K2 a dash with a space on a side and a double hyphen and a long dash still pause`() {
        assertTrue("—" in ps("He waited -- nothing happened."))
        assertTrue("—" in ps("He waited - nothing happened."))
        assertTrue("—" in ps("He waited – nothing happened."))
        assertTrue("—" in ps("He waited—nothing happened."))
        assertTrue("—" in ps("pre- and post-war"))
    }

    @Test
    fun `K3 a hyphen or en dash between digits reads to`() {
        assertReadsAs("The war lasted from 1914 to 1918.", "The war lasted from 1914–1918.")
        assertReadsAs("See pages 12 to 15.", "See pages 12-15.")
    }

    @Test
    fun `K3 three or more digit groups are read as separate numbers`() {
        assertReadsAs("Call 555 123 4567 now.", "Call 555-123-4567 now.")
        assertReadsAs("ISBN 978 0 14 143951 8", "ISBN 978-0-14-143951-8")
    }

    @Test
    fun `K4 a hyphen before a digit at the start or after a space reads minus`() {
        assertReadsAs("Temperatures fell to minus 5 overnight.", "Temperatures fell to -5 overnight.")
        assertReadsAs("minus 5 degrees", "-5 degrees")
    }

    @Test
    fun `review 2 minus after a bracket or an opening quote and the minus sign`() {
        assertReadsAs("It was (minus 5) outside.", "It was (-5) outside.")
        assertReadsAs("He said \"minus 5\" twice.", "He said \"-5\" twice.")
        assertReadsAs("He said “minus 5” twice.", "He said “-5” twice.")
        assertReadsAs("minus 5 degrees", "\u22125 degrees")
        assertReadsAs("It fell to minus 5.", "It fell to \u22125.")
        assertReadsAs("8 minus 3", "8\u22123")
    }

    @Test
    fun `K6 times read as a clock reads them`() {
        assertReadsAs("It was three forty five.", "It was 3:45.")
        assertReadsAs("We met at three oh five p.m. and left at ten o'clock.", "We met at 3:05 p.m. and left at 10:00.")
        assertReadsAs("The train left at twenty three fifty nine.", "The train left at 23:59.")
        assertReadsAs("John three sixteen", "John 3:16")
    }

    @Test
    fun `review 1 an H MM SS time is left alone`() {
        // Read as three numbers with their colons, as before this run: no clock reading inside it.
        for ((h, m, sec) in listOf(Triple("12", "30", "45"), Triple("12", "05", "30"), Triple("1", "15", "20"))) {
            val read = ps("$h:$m:$sec")
            assertEquals(ps(h) + ":" + ps(m) + ":" + ps(sec), read, "for '$h:$m:$sec'")
        }
    }

    @Test
    fun `K7 etc keeps the full stop when a capitalised word follows`() {
        assertTrue("ɛtsˈɛTəɹə. ðˈɛn" in ps("They sold fruit, nuts, etc. Then they left."), ps("They sold fruit, nuts, etc. Then they left."))
        // A lower-case word after it, or a title before a name: no sentence end (UNCHANGED below).
    }

    @Test
    fun `Jr and Sr before a capitalised word keep the full stop`() {
        // Changed in the dup-r4-speech fix round: "King Jr. He spoke" lost its sentence end;
        // "King Jr. Day" now gets a short pause instead.
        for (text in listOf("Martin Luther King Jr. He spoke", "Smith Sr. Then left")) {
            assertTrue('.' in ps(text), "for '$text': ${ps(text)}")
        }
        assertTrue('.' !in ps("King Jr. was born"), ps("King Jr. was born"))
    }

    @Test
    fun `ordinary words and units are not read as abbreviations`() {
        assertNotEquals(ps("He was six fort tall."), ps("He was six ft. tall."))
        assertNotEquals(ps("I don't care a figure Let us go."), ps("I don't care a fig. Let us go."))
        assertReadsAs("They drove to Fort Worth.", "They drove to Ft. Worth.")
        assertReadsAs("See figure 2.", "See fig. 2.")
        assertReadsAs("Volume two, Chapter four.", "Vol. II, Ch. IV.")
    }

    @Test
    fun `K8 e g and i e read as words and a m and p m stay letters`() {
        assertReadsAs("Fruit, for example apples.", "Fruit, e.g. apples.")
        assertReadsAs("Fruit, for example, apples.", "Fruit, e.g., apples.")
        assertReadsAs("The capital, that is, Paris.", "The capital, i.e., Paris.")
        assertReadsAs("for example this.", "E.g. this.") // the spelled words take no capital stress
        assertEquals("ˌAˈɛm", ps("a.m."))
        assertEquals("pˌiˈɛm", ps("p.m."))
    }

    @Test
    fun `K9 a dropped symbol leaves a word break`() {
        assertReadsAs("Read and or skim it.", "Read and/or skim it.")
        for (symbol in listOf("*", "_", "#", "~", "=")) assertReadsAs("red blue", "red${symbol}blue")
    }

    @Test
    fun `sentences with none of these cases read as before`() {
        UNCHANGED.forEach { (text, phonemes) -> assertEquals(phonemes, ps(text), "for '$text'") }
    }

    private companion object {
        // Recorded on f63486a43, before this run's changes.
        val UNCHANGED = listOf(
            "She bought apples, pears, and, after some thought, a melon." to "ʃˌi bˈɔt ˈæpᵊlz, pˈɛɹz, ænd, ˈæftəɹ sˌʌm θˈɔt, ɐ mˈɛlən.",
            "I was going to tell you—but you already know." to "ˌI wʌz ɡˈOɪŋ tə tˈɛl ju—bˌʌt ju ˌɔlɹˈɛdi nˈO.",
            "The house—old, grey, half-ruined—stood alone on the hill." to "ðə hˈWs—ˈOld, ɡɹˈA, hˌæfɹˈuˌɪnd—stˈʊd əlˈOn ˌɔn ðə hˈɪl.",
            "He waited -- nothing happened." to "hˌi wˈATᵻd — nˈʌθɪŋ hˈæpənd.",
            "A well-known, twenty-five-year-old actor." to "ɐ wˈɛlnˈOn, twˈɛntifˌIvjˌɪɹˈOld ˈæktəɹ.",
            "Well... I suppose so." to "wˈɛl... ˌI səpˈOz sˌO.",
            "And then … nothing." to "ˌænd ðˈɛn … nˈʌθɪŋ.",
            "The letter (which arrived late) changed everything." to "ðə lˈɛTəɹ (wˌɪʧ əɹˈIvd lˈAt) ʧˈAnʤd ˈɛvəɹiθˌɪŋ.",
            "\"Come here,\" she said, \"and sit down.\"" to "“kˈʌm hˈɪɹ,” ʃi sˈɛd, “ænd sˈɪt dˌWn.”",
            "\"Are you coming?\" he asked." to "“ˌɑɹ ju kˈʌmɪŋ?” hi ˈæskt.",
            "\"He told me, 'Never again,'\" she whispered." to "“hˌi tˈOld mˌi, nˈɛvəɹ əɡˈɛn,” ʃi wˈɪspəɹd.",
            "Mr. and Mrs. Smith met Dr. Jones on St. James Street." to "mˈɪstəɹ ænd mˈɪsɪz smˈɪθ mˈɛt dˈɑktəɹ ʤˈOnz ˌɔn sˈAnt ʤˈAmz stɹˈit.",
            "J. R. R. Tolkien wrote it." to "ʤˈA. ˈɑɹ. ˈɑɹ. tˈɔlkiˌɛn ɹˈOt ɪt.",
            "It cost $4.50, about 20% more than last year." to "ˌɪt kˈɔst fˈɔɹ dˈɑləɹz ænd fˈɪfti sˈɛnts, əbˈWt twˈɛnti pəɹsˈɛnt mˈɔɹ ðən lˈæst jˈɪɹ.",
            "In the 1920s, and again in 1066 and 2001." to "ɪn ðə nˌIntˈin hˈʌndɹəd twˈɛntiz, ænd əɡˈɛn ɪn wˈʌn θˈWzᵊnd sˈɪksti sˈɪks ænd tˈu θˈWzᵊnd wˈʌn.",
            "Chapter IV. Henry VIII ruled England. I said no." to "ʧˈæptəɹ fˈɔɹ. hˈɛnɹi ði ˈAθ ɹˈuld ˈɪŋɡlənd. ˌI sˈɛd nˈO.",
            "On the 21st floor, 5 km away, it was 30°C." to "ˌɔn ðə twˈɛnti fˈɜɹst flˈɔɹ, fˈIv kˈɛm əwˈA, ɪt wʌz θˈɜɹTisˈi.",
            "He had one rule: never lie; everything else could wait." to "hˌi hæd wˈʌn ɹˈul: nˈɛvəɹ lˈI; ˈɛvəɹiθˌɪŋ ˈɛls kʊd wˈAt.",
            "No. Never. Not once." to "nˈO. nˈɛvəɹ. nˌɑt wˈʌns.",
            "You did what?!" to "jˌu dˈɪd wˌʌt?!",
            "Martin Luther King Jr. was born in Atlanta." to "mˈɑɹtᵊn lˈuθəɹ kˈɪŋ ʤˈunjəɹ wʌz bˈɔɹn ɪn ətlˈæntə.",
            "We left at 9 a.m. sharp." to "wˌi lˈɛft æt nˈIn ˌAˈɛm ʃˈɑɹp.",
        )
    }
}
