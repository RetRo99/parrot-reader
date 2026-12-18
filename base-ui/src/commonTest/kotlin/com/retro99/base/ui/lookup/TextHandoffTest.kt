package com.retro99.base.ui.lookup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextHandoffTest {
    @Test fun `lookup choice keys round trip`() {
        listOf(LookupChoice.Parrot, LookupChoice.Ask, LookupChoice.Target("com.livio.app/.Define")).forEach {
            assertEquals(it, LookupChoice.parse(it.key))
        }
    }

    @Test fun `an unreadable or empty stored choice is Parrot's dictionary`() {
        listOf(null, "", "app:", "nonsense", "APP:x").forEach { assertEquals(LookupChoice.Parrot, LookupChoice.parse(it), "for '$it'") }
    }

    @Test fun `short text is only tidied`() {
        assertEquals(HandoffText("two words", false), HandoffText.prepare("  two \n\t words ", 100))
    }

    @Test fun `text over the limit is cut on a word edge and flagged`() {
        val text = "alpha beta gamma delta epsilon"
        val cut = HandoffText.prepare(text, 22)
        assertTrue(cut.trimmed)
        assertEquals("alpha beta gamma delta", cut.text)
    }

    @Test fun `a long word with no space is cut at the limit`() {
        val cut = HandoffText.prepare("x".repeat(50), 10)
        assertEquals(HandoffText("x".repeat(10), true), cut)
    }

    @Test fun `a cut never leaves half an emoji`() {
        val cut = HandoffText.prepare("ab" + "😀".repeat(5), 3)
        assertTrue(cut.trimmed)
        assertEquals("ab", cut.text)
    }

    @Test fun `text exactly at the limit is not flagged`() {
        assertFalse(HandoffText.prepare("a".repeat(10), 10).trimmed)
    }

    @Test fun `translate prefers Google Translate then the translate action then the chooser`() {
        assertEquals(TranslatePlan.GoogleTranslate, translatePlan(true, true, true))
        assertEquals(TranslatePlan.TranslateAction, translatePlan(false, true, true))
        assertEquals(TranslatePlan.Chooser, translatePlan(false, false, true))
        assertEquals(TranslatePlan.None, translatePlan(false, false, false))
    }

    @Test fun `a chosen app that is installed is opened directly`() {
        assertEquals(LookupPlan.Direct("a/b"), resolveLookupPlan(LookupChoice.Target("a/b"), setOf("a/b"), canAsk = true))
    }

    @Test fun `a chosen app that was uninstalled falls back to asking`() {
        assertEquals(LookupPlan.Chooser, resolveLookupPlan(LookupChoice.Target("gone"), setOf("a/b"), canAsk = true))
    }

    @Test fun `Parrot's choice asks where asking exists and has no plan elsewhere`() {
        assertEquals(LookupPlan.Chooser, resolveLookupPlan(LookupChoice.Parrot, emptySet(), canAsk = true))
        assertNull(resolveLookupPlan(LookupChoice.Parrot, emptySet(), canAsk = false))
    }

    @Test fun `Wiktionary follows the book's language`() {
        assertEquals("https://fr.wiktionary.org/w/index.php?search=bonjour", WebHandoffUrls.wiktionary("bonjour", "fr-CA"))
        assertEquals("https://de.wiktionary.org/w/index.php?search=Haus", WebHandoffUrls.wiktionary("Haus", "ger"))
    }

    @Test fun `an unknown or missing language uses English Wiktionary`() {
        assertEquals("en", WebHandoffUrls.wikiLanguage(null))
        assertEquals("en", WebHandoffUrls.wikiLanguage("enochian"))
        assertEquals("en", WebHandoffUrls.wikiLanguage("  "))
        assertEquals("https://en.wiktionary.org/w/index.php?search=word", WebHandoffUrls.wiktionary("word", "fil"))
    }

    @Test fun `a phrase keeps single spaces in the search`() {
        assertEquals("https://en.wiktionary.org/w/index.php?search=Ice%20cream", WebHandoffUrls.wiktionary(" Ice \n cream ", null))
    }

    @Test fun `non ASCII letters are percent encoded as UTF-8`() {
        assertEquals("caf%C3%A9", WebHandoffUrls.percentEncode("café"))
        assertEquals("https://es.wiktionary.org/w/index.php?search=ni%C3%B1o", WebHandoffUrls.wiktionary("niño", "es"))
        assertEquals("a%20b%26c%3Dd%2Fe", WebHandoffUrls.percentEncode("a b&c=d/e"))
    }

    @Test fun `Wikipedia uses the same language rule`() {
        assertEquals("https://it.wikipedia.org/w/index.php?search=Roma", WebHandoffUrls.wikipedia("Roma", "it"))
    }

    @Test fun `Google Translate gets the text and the target language`() {
        assertEquals(
            "https://translate.google.com/?sl=auto&tl=sl&text=Dober%20dan%3F&op=translate",
            WebHandoffUrls.googleTranslate("Dober dan?", "sl"),
        )
    }

    @Test fun `DeepL writes a slash in the text as an escaped slash`() {
        assertEquals("https://www.deepl.com/translator#auto/de/and%5C%2For", WebHandoffUrls.deepl("and/or", "de"))
    }

    private fun assertUrlsFit(text: String) {
        val fit = WebHandoffUrls.fitText(text)
        assertTrue(fit.trimmed)
        assertTrue(fit.text.isNotEmpty())
        listOf(
            WebHandoffUrls.googleTranslate(fit.text, "sl"), WebHandoffUrls.deepl(fit.text, "sl"),
            WebHandoffUrls.wiktionary(fit.text, "fr"), WebHandoffUrls.wikipedia(fit.text, "fr"),
        ).forEach { assertTrue(it.length <= WebHandoffUrls.MAX_URL_CHARS, "url of ${it.length} characters") }
    }

    @Test fun `a long CJK text still gives a short address`() = assertUrlsFit("漢字".repeat(900))

    @Test fun `a long accented text still gives a short address`() = assertUrlsFit("éàü ".repeat(400))

    @Test fun `a long text of slashes still gives a short address for DeepL`() = assertUrlsFit("/".repeat(1400))

    @Test fun `a short text is not cut by the address cap`() {
        assertEquals(HandoffText("Dober dan?", false), WebHandoffUrls.fitText(" Dober  dan? "))
    }
}
