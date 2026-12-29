package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Cast's quote marks come from the language's own string, and the sleep timer's fade-out copy is translated everywhere. */
class CastStringsTest {
    private val languages = translatedLanguages

    private fun string(language: String?, name: String): String? {
        val dir = if (language == null) "values" else "values-$language"
        val xml = File("src/commonMain/composeResources/$dir/strings.xml").readText()
        return Regex("""<string name="$name"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)
    }

    @Test fun `the selected quote is shown in each language's own quote marks`() {
        val expected = mapOf(
            null to ("“" to "”"), "de" to ("„" to "“"), "es" to ("«" to "»"),
            "fr" to ("« " to " »"), "pt" to ("“" to "”"), "it" to ("«" to "»"),
            "sl" to ("„" to "“"),
            "nl" to ("“" to "”"),
            "pl" to ("„" to "”"),
            "sv" to ("”" to "”"),
            "da" to ("»" to "«"),
            "nb" to ("«" to "»"),
            "fi" to ("”" to "”"),
            "cs" to ("„" to "“"),
            "hu" to ("„" to "”"),
            "ro" to ("„" to "”"),
            "uk" to ("«" to "»"),
            "ru" to ("«" to "»"),
            "tr" to ("“" to "”"),
            "el" to ("«" to "»"),
            "hr" to ("„" to "“"),
        )
        for ((language, marks) in expected) {
            val text = assertNotNull(string(language, "cast_quoted"), "cast_quoted missing in ${language ?: "en"}")
            assertEquals(marks.first + "%1\$s" + marks.second, text, "quote marks in ${language ?: "en"}")
        }
    }

    @Test fun `the sleep timer fade out strings are translated in every language`() {
        for (name in listOf("sleep_timer_fade_out", "sleep_timer_fade_out_sub")) {
            val english = assertNotNull(string(null, name))
            for (language in languages) {
                val text = assertNotNull(string(language, name), "$name missing in $language")
                assertNotEquals(english, text, "$name is still English in $language")
                assertTrue(text.isNotBlank())
            }
        }
    }
}
