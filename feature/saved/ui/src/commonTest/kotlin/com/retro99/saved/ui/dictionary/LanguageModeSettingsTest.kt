package com.retro99.saved.ui.dictionary

import com.retro99.base.ui.translate.LanguageMode
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first

/**
 * LanguageMode and LanguageModeSettings as they were on develop before Listen translated
 * (git show origin/develop:base-ui/.../SentenceTranslation.kt, LanguageModeSettings.kt): what an older build does with the stored value.
 */
private enum class OlderLanguageMode(val key: String) {
    Off("off"), Sheet("sheet"), Bilingual("bilingual");
    companion object { fun parse(key: String?): OlderLanguageMode = entries.firstOrNull { it.key == key } ?: Off }
}

class LanguageModeSettingsTest {
    private val preferences = InMemoryPreferences()
    private val settings = LanguageModeSettings(preferences)

    @Test fun `a book starts with language mode off`() =
        assertEquals(LanguageMode.Off, settings.mode("book-1"))

    @Test fun `the mode is kept per book`() {
        settings.setMode("book-1", LanguageMode.Bilingual)
        settings.setMode("book-2", LanguageMode.Sheet)
        val again = LanguageModeSettings(preferences)
        assertEquals(LanguageMode.Bilingual, again.mode("book-1"))
        assertEquals(LanguageMode.Sheet, again.mode("book-2"))
        assertEquals(LanguageMode.Off, again.mode("book-3"))
    }

    @Test fun `listen translated is kept per book as listen and reads translations`() {
        settings.setMode("book-1", LanguageMode.Listen)
        assertEquals("listen", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("book-1")))
        assertEquals(LanguageMode.Listen, LanguageModeSettings(preferences).mode("book-1"))
        assertEquals(LanguageMode.Off, LanguageModeSettings(preferences).mode("book-2"))
        assertEquals(listOf(false, false, true, true), LanguageMode.entries.map { it.readsTranslations })
        assertEquals(LanguageMode.Off, LanguageMode.parse("from-a-newer-version"))
    }

    @Test fun `an older build reads listen as off and its own toggle replaces it`() {
        val key = PreferencesKey.BookLanguageMode("book-1")
        settings.setMode("book-1", LanguageMode.Listen)
        assertEquals(OlderLanguageMode.Off, OlderLanguageMode.parse(preferences.getStringOrNull(key)), "nothing breaks: it is Off there")
        // The older build's setMode(Sheet) is putString(key, "sheet"): the person turning language mode on there ends Listen here.
        preferences.putString(key, OlderLanguageMode.Sheet.key)
        assertEquals(LanguageMode.Sheet, settings.mode("book-1"))
    }

    @Test fun `turning a book's mode off removes the stored value`() {
        settings.setMode("book-1", LanguageMode.Sheet)
        settings.setMode("book-1", LanguageMode.Off)
        assertEquals(null, preferences.getStringOrNull(PreferencesKey.BookLanguageMode("book-1")))
    }

    @Test fun `the target is the app language until the person picks one`() {
        assertEquals("de", settings.target("de-AT"))
        settings.target = "fr"
        assertEquals("fr", settings.target("de-AT"))
    }

    @Test fun `each book keeps its own target and a book with no pick follows the last pick`() = kotlinx.coroutines.test.runTest {
        settings.setTarget("de", "german-book", emptyList())
        settings.setTarget("es-MX", "spanish-book", emptyList())
        assertEquals("de", settings.target("en", "german-book", emptyList()))
        assertEquals("es", settings.target("en", "spanish-book", emptyList()))
        assertEquals("es", settings.target("en", "new-book", emptyList()))
        assertEquals("de", settings.observeTarget("german-book", emptyList()).first())
        assertEquals("es", settings.observeTarget("new-book", emptyList()).first())
    }

    @Test fun `a linked copy shows the target picked on another copy`() {
        settings.setTarget("fr", "library-copy", listOf("library-copy", "server-copy"))
        settings.setTarget("de", "other-book", emptyList())
        assertEquals("fr", settings.target("en", "server-copy", listOf("library-copy", "server-copy")))
    }

    @Test fun `a stored target is kept as a base tag`() {
        preferences.putString(PreferencesKey.LanguageTarget, "PT-br")
        assertEquals("pt", settings.target("en"))
    }

    // A linked book opens as any of its copies: each copy keeps the same value, so whichever opens shows it.
    // Copies are given in the order a read falls back through: the library copy first, then the others by id.
    private val library = "library-copy"
    private val server = "server-copy"
    private val copies = listOf(library, server)
    private fun bookKey(id: String) = PreferencesKey.BookLanguageMode(id)
    private suspend fun shown(opened: String, linked: List<String>) = settings.observeMode(opened, linked).first()

    @Test fun `off set on one linked copy shows as off on the other`() = kotlinx.coroutines.test.runTest {
        settings.setMode(library, LanguageMode.Sheet, copies)
        settings.setMode(server, LanguageMode.Off, copies)
        assertEquals(LanguageMode.Off, shown(library, copies))
        assertEquals(LanguageMode.Off, shown(server, copies))
    }

    @Test fun `off is stored as the value off under every copy and an older build reads it as off`() = kotlinx.coroutines.test.runTest {
        settings.setMode(library, LanguageMode.Sheet, copies)
        settings.setMode(library, LanguageMode.Off, copies)
        copies.forEach {
            assertEquals("off", preferences.getStringOrNull(bookKey(it)))
            assertEquals(OlderLanguageMode.Off, OlderLanguageMode.parse(preferences.getStringOrNull(bookKey(it))))
        }
    }

    @Test fun `copies unlinked after a choice both show it whichever opens first`() = kotlinx.coroutines.test.runTest {
        settings.setMode(library, LanguageMode.Listen, copies)
        assertEquals(LanguageMode.Listen, shown(server, listOf(server)))
        assertEquals(LanguageMode.Listen, shown(library, listOf(library)))
    }

    @Test fun `a leftover key on another copy cannot turn off back on`() = kotlinx.coroutines.test.runTest {
        preferences.putString(bookKey(server), "sheet")
        preferences.putString(bookKey(library), "off")
        assertEquals(LanguageMode.Off, shown(library, copies))
    }

    @Test fun `a copy linked later with a smaller id and no key shows the book's value`() = kotlinx.coroutines.test.runTest {
        settings.setMode(server, LanguageMode.Listen, listOf(server))
        assertEquals(LanguageMode.Listen, shown("a-new", listOf(server, "a-new")))
        settings.setMode("a-new", LanguageMode.Off, listOf(server, "a-new"))
        assertEquals(LanguageMode.Off, shown(server, listOf(server, "a-new")))
    }

    @Test fun `reading writes nothing and removes nothing`() = kotlinx.coroutines.test.runTest {
        preferences.putString(bookKey(server), "sheet")
        val before = preferences.getStringOrNull(bookKey(library)) to preferences.getStringOrNull(bookKey(server))
        assertEquals(LanguageMode.Sheet, shown(library, copies))
        assertEquals(before, preferences.getStringOrNull(bookKey(library)) to preferences.getStringOrNull(bookKey(server)))
    }
}
