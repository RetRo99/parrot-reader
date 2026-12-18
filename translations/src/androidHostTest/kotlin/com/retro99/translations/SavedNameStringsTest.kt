package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The screen is called Saved everywhere: no string keeps the old name "Notes & highlights" (QA-BUG-0851). */
class SavedNameStringsTest {
    private val dirs = File("src/commonMain/composeResources").listFiles { f -> f.name.startsWith("values") }!!

    @Test fun `no string value is the old Notes and highlights name`() {
        val old = Regex("""<string name="([^"]+)"[^>]*>(Notes &amp; highlights|Notas &amp; subrayados|Notes &amp; surlignages|Notizen &amp; Markierungen|Note &amp; evidenziazioni|Notas &amp; destaques)</string>""")
        val found = dirs.flatMap { d -> old.findAll(File(d, "strings.xml").readText()).map { "${d.name}:${it.groupValues[1]}" } }
        assertEquals(emptyList(), found)
    }

    @Test fun `the book page and library entry rows use the Saved tab name`() {
        val en = File("src/commonMain/composeResources/values/strings.xml").readText()
        assertTrue(Regex("""name="home_tab_saved"[^>]*>Saved<""").containsMatchIn(en))
        assertTrue(!en.contains("name=\"saved_library_entry\"") && !en.contains("name=\"saved_library_title\""), "old keys are gone")
    }
}
