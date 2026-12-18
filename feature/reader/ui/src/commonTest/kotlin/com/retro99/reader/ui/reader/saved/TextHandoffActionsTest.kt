package com.retro99.reader.ui.reader.saved

import com.retro99.base.ui.lookup.HandoffResult
import com.retro99.base.ui.lookup.LookupApp
import com.retro99.base.ui.lookup.LookupChoice
import com.retro99.base.ui.lookup.TextHandoff
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.saved.ui.dictionary.LookupSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeHandoff(
    var result: HandoffResult = HandoffResult.Opened,
    override val maxChars: Int = 40,
    override val canTranslate: Boolean = true,
    override val canAsk: Boolean = true,
    private val translatorList: List<LookupApp> = emptyList(),
) : TextHandoff {
    var lookedUp: Triple<String, LookupChoice, String?>? = null
    var translated: Pair<String, String?>? = null
    override fun lookupTargets() = emptyList<LookupApp>()
    override fun lookUp(word: String, choice: LookupChoice, bookLanguage: String?): HandoffResult {
        lookedUp = Triple(word, choice, bookLanguage)
        return result
    }
    override fun translators() = translatorList
    override fun translate(text: String, translatorId: String?): HandoffResult {
        translated = text to translatorId
        return result
    }
}

class TextHandoffActionsTest {
    private val settings = LookupSettings(InMemoryPreferences())
    private val fake = FakeHandoff()
    private val actions = TextHandoffActions(fake, settings)

    @Test fun `look up hands the word and the book's language over`() {
        assertEquals(HandoffOutcome(HandoffKind.Opened), actions.lookUp("  serendipity ", "fr"))
        assertEquals(Triple("serendipity", LookupChoice.Parrot, "fr"), fake.lookedUp)
    }

    @Test fun `look up passes the chosen app`() {
        settings.choice = LookupChoice.Target("process:a/b")
        actions.lookUp("word", null)
        assertEquals(LookupChoice.Target("process:a/b"), fake.lookedUp?.second)
    }

    @Test fun `a very long selection is cut and the outcome says so`() {
        val outcome = actions.lookUp("word ".repeat(40), "en")
        assertEquals(HandoffOutcome(HandoffKind.Opened, trimmed = true), outcome)
        assertTrue(fake.lookedUp!!.first.length <= 40)
    }

    @Test fun `no app is a clear outcome and not an exception`() {
        fake.result = HandoffResult.NoApp
        assertEquals(HandoffKind.NoApp, actions.lookUp("word", "en").kind)
        assertEquals(HandoffKind.NoApp, run { settings.translateNoticeAccepted = true; actions.translate("hola").kind })
    }

    @Test fun `a refused hand over is reported as failed`() {
        fake.result = HandoffResult.Failed
        assertEquals(HandoffKind.Failed, actions.lookUp("word", "en").kind)
    }

    @Test fun `a blocked pop-up is reported as blocked and not as opened`() {
        fake.result = HandoffResult.Blocked
        assertEquals(HandoffKind.Blocked, actions.lookUp("word", "en").kind)
        settings.translateNoticeAccepted = true
        assertEquals(HandoffKind.Blocked, actions.translate("hola").kind)
    }

    @Test fun `a blank selection is never handed over`() {
        assertEquals(HandoffKind.EmptySelection, actions.lookUp("  \n ", "en").kind)
        assertNull(fake.lookedUp)
    }

    @Test fun `a blank selection says so before the first Translate notice`() {
        assertEquals(HandoffKind.EmptySelection, actions.translate(" \n ").kind)
        actions.acceptNotice()
        assertEquals(HandoffKind.EmptySelection, actions.translate("").kind)
        assertNull(fake.translated)
    }

    @Test fun `where there is no other option no definition is its own outcome`() {
        val iphone = TextHandoffActions(FakeHandoff(result = HandoffResult.NoApp, canAsk = false), settings)
        assertEquals(HandoffKind.NoDefinition, iphone.lookUp("zzzz", "en").kind)
    }

    @Test fun `the first Translate waits for the notice and sends nothing`() {
        assertEquals(HandoffKind.NeedsNotice, actions.translate("hola").kind)
        assertNull(fake.translated)
    }

    @Test fun `after the notice is accepted Translate goes ahead`() {
        actions.acceptNotice()
        assertEquals(HandoffOutcome(HandoffKind.Opened), actions.translate("hola"))
        assertEquals("hola" to null, fake.translated)
    }

    @Test fun `turning Translate off stops it for good`() {
        actions.acceptNotice()
        actions.turnOffTranslate()
        assertFalse(actions.translateOffered)
        assertEquals(HandoffKind.Off, actions.translate("hola").kind)
        assertNull(fake.translated)
    }

    @Test fun `a platform with no translator hides Translate`() {
        assertFalse(TextHandoffActions(FakeHandoff(canTranslate = false), settings).translateOffered)
    }

    @Test fun `web uses the chosen translator or the first when it is unknown`() {
        val web = FakeHandoff(translatorList = listOf(LookupApp("google", "Google"), LookupApp("deepl", "DeepL")))
        val webActions = TextHandoffActions(web, settings)
        webActions.acceptNotice()
        settings.webTranslator = "deepl"
        webActions.translate("hola")
        assertEquals("deepl", web.translated?.second)
        settings.webTranslator = "removed-translator"
        webActions.translate("hola")
        assertEquals("google", web.translated?.second)
    }

    @Test fun `a long text to translate is cut and flagged`() {
        actions.acceptNotice()
        assertEquals(HandoffOutcome(HandoffKind.Opened, trimmed = true), actions.translate("palabra ".repeat(30)))
    }

    @Test fun `the built in definition shows only while Parrot's dictionary is chosen`() {
        assertTrue(actions.showsBuiltInDefinition)
        settings.choice = LookupChoice.Ask
        assertFalse(actions.showsBuiltInDefinition)
        settings.choice = LookupChoice.Target("app:x")
        assertFalse(actions.showsBuiltInDefinition)
    }
}
