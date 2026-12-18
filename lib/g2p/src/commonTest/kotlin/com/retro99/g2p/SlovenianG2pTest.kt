package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SlovenianG2pTest {
    private val g2p = SlovenianG2p()

    @Test
    fun `letters with a caron and the l and v sounds`() {
        assertEquals("tʃˈaːs", g2p.phonemize("čas"))
        assertEquals("ʒˈiːʋɛ", g2p.phonemize("Žive"))
        assertEquals("ɡlˈaːwnɔ", g2p.phonemize("glavno"))
        assertEquals("ljubljˈaːna", g2p.phonemize("Ljubljana"))
    }

    @Test
    fun `stress is on the penultimate syllable and a one syllable word is stressed`() {
        assertEquals("mˈeːstɔ", g2p.phonemize("mesto"))
        assertEquals("slɔʋɛnˈiːjɛ", g2p.phonemize("Slovenije"))
        assertEquals("ˈiːn", g2p.phonemize("in"))
    }

    @Test
    fun `verb forms in il and al are stressed on the last syllable and clitics are not stressed`() {
        assertEquals("ɡɔʋɔrˈiːw", g2p.phonemize("govoril"))
        assertEquals("jɛ", g2p.phonemize("je"))
        assertEquals("səm", g2p.phonemize("sem"))
    }

    @Test
    fun `a final obstruent is devoiced and the voicing carries over a word boundary`() {
        assertEquals("jˈaːs prikˈiːmam", g2p.phonemize("Jaz prikimam"))
        assertEquals("prˈoːzd bˈoː", g2p.phonemize("prost bo"))
    }

    @Test
    fun `a one letter preposition joins the next word`() {
        assertEquals("uʃˈoːlɔ", g2p.phonemize("v šolo"))
        assertEquals("zdˈoːma", g2p.phonemize("z doma"))
    }

    @Test
    fun `punctuation stays and quotes drop`() {
        assertEquals("kˈoː, kjˈeːr", g2p.phonemize("ko, \"kjer\""))
        assertEquals("tˈiːhɔ.", g2p.phonemize("tiho."))
    }

    @Test
    fun `an empty text and digits give no phonemes`() {
        assertEquals("", g2p.phonemize(""))
        assertEquals("tˈiːhɔ", g2p.phonemize("tiho 123"))
    }

    @Test
    fun `a Latin letter with a diacritic is spoken as its nearest Slovenian sound and nothing is dropped`() {
        assertEquals(g2p.phonemize("cafe"), g2p.phonemize("café"))
        assertEquals(g2p.phonemize("uber"), g2p.phonemize("über"))
        assertEquals(g2p.phonemize("Zoe"), g2p.phonemize("Zoë"))
        assertEquals(g2p.phonemize("naive"), g2p.phonemize("naïve"))
        assertEquals(g2p.phonemize("senjor"), g2p.phonemize("señor"))
        assertEquals(g2p.phonemize("cafe"), g2p.phonemize("cafe\u0301")) // a combining accent
    }

    @Test
    fun `a word in another script is skipped whole and its neighbours stay whole`() {
        assertEquals(g2p.phonemize("hiša dom"), g2p.phonemize("hiša привет dom"))
        assertEquals(g2p.phonemize("hiša dom"), g2p.phonemize("hiša 日本 dom"))
        assertEquals("", g2p.phonemize("привет"))
    }

    @Test
    fun `a quote and a dash separate words and a comma stays a pause`() {
        assertEquals(g2p.phonemize("ko kjer"), g2p.phonemize("ko \u2013 kjer"))
        assertEquals(g2p.phonemize("ko kjer"), g2p.phonemize("\u201Eko\u201C \u2014 \u201Ekjer\u201C"))
        assertEquals(g2p.phonemize("ko, kjer"), g2p.phonemize("\u201Eko\u201C, kjer"))
    }

    /**
     * sl-golden.tsv pins what our rules give today for 200 public-domain sentences (sl.wikisource.org), so a rule change
     * shows up as a diff to look at. The expectations are our own output, checked by hand against Slovenian orthoepy; they
     * are not espeak's (that comparison is tools/sl-artur/espeak_compare.py, run on a Mac, its output never committed).
     */
    @Test
    fun `the golden fixture is reproduced exactly`() {
        val lines = TestData.fixture("sl-golden.tsv").lines().filter { it.isNotBlank() }
        assertEquals(200, lines.size)
        val wrong = lines.map { it.split('\t') }.filter { (text, phonemes) -> g2p.phonemize(text) != phonemes }
        assertTrue(wrong.isEmpty(), "differs on ${wrong.size} lines, first: ${wrong.firstOrNull()?.get(0)}")
    }
}
