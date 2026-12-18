package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** QA-BUG-2127: You > Sync & sources (title, subtitle, status lines, buttons) stayed English in German and Portuguese. */
class SourcesStringsTest {
    private val languages = listOf("de", "es", "fr", "pt", "it")
    private val names = listOf(
        "sources_title", "sources_subtitle", "sources_connected", "sources_syncing", "sources_failed", "sources_signed_out",
        "sources_not_set_up", "sources_offline", "sources_off", "sources_loading", "sources_connect", "sources_check",
        "sources_manage", "sources_fix", "sources_slow",
    )

    private fun string(language: String?, name: String): String? {
        val dir = if (language == null) "values" else "values-$language"
        val xml = File("src/commonMain/composeResources/$dir/strings.xml").readText()
        return Regex("""<string name="$name"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)
    }

    @Test fun `the Sync and sources page is translated in every language`() {
        for (name in names) {
            val english = assertNotNull(string(null, name), "$name missing in English")
            for (language in languages) {
                val text = assertNotNull(string(language, name), "$name missing in $language")
                assertNotEquals(english, text, "$name is still English in $language")
                assertTrue(text.isNotBlank())
            }
        }
    }
}
