package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every translated string keeps the placeholders, escapes and entities of the English one, and names nothing the English does not. */
class TranslationPlaceholdersTest {
    private val root = File("src/commonMain/composeResources")
    private val languages = listOf("de", "es", "fr", "pt", "it")

    private val token = Regex("""%\d*\$?[sd]|\\n|\\t|\\\\|\\u[0-9a-fA-F]{4}|&\w+;""")

    /** key ("s:name" or "p:name:quantity") to text, in the file's own spelling. */
    private fun read(dir: String): Map<String, String> {
        val text = File(root, "$dir/strings.xml").readText()
        val out = LinkedHashMap<String, String>()
        for (m in Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>|<plurals name="([^"]+)"[^>]*>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).findAll(text)) {
            if (m.groupValues[1].isNotEmpty()) {
                out["s:${m.groupValues[1]}"] = m.groupValues[2]
            } else {
                for (item in Regex("""<item quantity="(\w+)">(.*?)</item>""", RegexOption.DOT_MATCHES_ALL).findAll(m.groupValues[4])) {
                    out["p:${m.groupValues[3]}:${item.groupValues[1]}"] = item.groupValues[2]
                }
            }
        }
        return out
    }

    private fun tokens(s: String) = token.findAll(s).map { it.value }.groupingBy { it }.eachCount()

    /**
     * Which argument is which type: `%1$s %2$d` is {1: s, 2: d}, and a plain `%s %d` the same by order.
     * A translation may reorder positional ones, never change what an argument is.
     */
    private fun argumentTypes(s: String): Map<Int, Char> {
        val out = LinkedHashMap<Int, Char>()
        var next = 1
        for (m in Regex("""%(\d+\$)?[sd]""").findAll(s)) {
            val index = m.groupValues[1].dropLast(1).toIntOrNull() ?: next++
            out[index] = m.value.last()
        }
        return out
    }

    /** What is wrong with [text] as the translation of [original], or null. */
    private fun withoutArguments(s: String) = tokens(s).filterKeys { !it.startsWith("%") }

    private fun fault(original: String, text: String): String? = when {
        withoutArguments(text) != withoutArguments(original) -> "${withoutArguments(original)} became ${withoutArguments(text)}"
        argumentTypes(text) != argumentTypes(original) -> "arguments ${argumentTypes(original)} became ${argumentTypes(text)}"
        else -> null
    }

    @Test
    fun everyTranslatedStringKeepsTheEnglishPlaceholders() {
        val english = read("values")
        assertTrue(english.size > 3000)
        for (lang in languages) {
            val translated = read("values-$lang")
            // Keys in only one file are for another test to count: work in progress elsewhere adds and renames English strings.
            val faults = translated.mapNotNull { (key, text) -> english[key]?.let { fault(it, text) }?.let { "$lang $key: $it" } }
            assertEquals(emptyList(), faults, "Strings that changed a placeholder, escape or entity")
        }
    }

    @Test
    fun theCheckSeesAReorderedAndASwappedPlaceholder() {
        assertEquals(null, fault("%1\$s has %2\$d", "%2\$d hat %1\$s"), "reordering is allowed")
        assertEquals(null, fault("%s of %d", "%s von %d"))
        assertTrue(fault("%1\$s has %2\$d", "%1\$d hat %2\$s") != null, "a swapped type crashes at run time")
        assertTrue(fault("%s of %d", "%d von %s") != null, "plain arguments are by order")
        assertTrue(fault("%1\$s", "%1\$s %2\$s") != null, "an extra argument")
        assertTrue(fault("a\\nb", "ab") != null, "a lost escape")
    }

    @Test
    fun everyLanguageTranslatesAlmostEverything() {
        val english = read("values")
        for (lang in languages) {
            val translated = read("values-$lang")
            val missing = english.keys - translated.keys
            val extra = translated.keys - english.keys
            // Reported, not failed: other branches add, rename and remove English strings. A large gap is a real fault.
            println("$lang: ${missing.size} of ${english.size} English strings have no translation, ${extra.size} translated keys are not in English: ${(missing + extra).take(20)}")
            assertTrue(missing.size * 100 < english.size * 15, "$lang misses ${missing.size} of ${english.size}")
            assertTrue(extra.size * 100 < english.size * 15, "$lang has ${extra.size} keys English does not")
        }
    }

    // The 15 percent allowance above let 116 onboarding strings ship English-only (QA-BUG-2629, -listen-4): for these there is none.
    @Test
    fun everyOnboardingStringIsTranslatedInEveryLanguage() {
        val onboarding = read("values").keys.filter { it.substringAfter(':').startsWith("onboarding_") }
        // R7 removed 8 keys (listen step, Storyteller field, voice preview) and added 7: 115.
        assertTrue(onboarding.size >= 115, "found ${onboarding.size} onboarding keys")
        for (lang in languages) {
            val missing = onboarding - read("values-$lang").keys
            assertEquals(emptyList(), missing, "$lang has no translation for these onboarding strings")
        }
    }

    // False friends found in review: Vorlesung is a lecture (read aloud is Vorlesen), and a rosé is a wine.
    @Test
    fun noKnownFalseFriendsAreLeft() {
        val bad = mapOf("de" to listOf("Vorlesung", "Rosé"))
        for ((lang, words) in bad) {
            val hits = read("values-$lang").filter { (_, text) -> words.any { it in text } }
            assertEquals(emptyMap(), hits, lang)
        }
    }

    // The system's per-app language picker lists only what the app declares.
    @Test
    fun theSystemLanguagePickersListEveryTranslation() {
        val wanted = (listOf("en") + languages).toSet()
        val android = File("../androidApp/src/main/res/xml/locales_config.xml").readText()
        assertEquals(wanted, Regex("""<locale\s+android:name="([^"]+)"""").findAll(android).map { it.groupValues[1] }.toSet(), "locales_config.xml")
        assertTrue("""android:localeConfig="@xml/locales_config"""" in File("../androidApp/src/main/AndroidManifest.xml").readText(), "the manifest names it")
        val plist = File("../iosApp/iosApp/Info.plist").readText()
        val ios = Regex("""<key>CFBundleLocalizations</key>\s*<array>(.*?)</array>""", RegexOption.DOT_MATCHES_ALL).find(plist)?.groupValues?.get(1).orEmpty()
        assertEquals(wanted, Regex("<string>([^<]+)</string>").findAll(ios).map { it.groupValues[1] }.toSet(), "CFBundleLocalizations")
        for (lang in languages) assertTrue(File(root, "values-$lang").isDirectory)
    }

    @Test
    fun legalLinksSayTheDocumentIsEnglish() {
        for (lang in languages) {
            val t = read("values-$lang")
            for (key in listOf("cloud_account_terms_link", "cloud_account_privacy_link", "settings_privacy_policy", "settings_terms")) {
                assertTrue(t.getValue("s:$key").endsWith(" (English)"), "$lang $key: ${t["s:$key"]}")
            }
        }
    }

    @Test
    fun aTranslationNeverUsesAMarkupCharacter() {
        for (lang in languages) {
            val faults = read("values-$lang").filter { (_, text) -> '<' in text || (text.contains('&') && text.replace(Regex("&(amp|lt);"), "").contains('&')) }
            assertEquals(emptyMap(), faults, lang)
        }
    }

    @Test
    fun brandNamesSurviveTranslation() {
        // German joins a name to the word after it with hyphens (Parrot-Cloud-Konto): the same name.
        val english = read("values")
        val brands = listOf("Parrot Cloud", "Audiobookshelf", "Storyteller", "KOReader", "Dropbox")
        for (lang in languages) {
            val faults = read("values-$lang").mapNotNull { (key, text) ->
                val original = english[key] ?: return@mapNotNull null
                val lost = brands.filter { it in original && it !in text.replace("${it.replace(' ', '-')}", it) }
                if (lost.isNotEmpty()) "$lang $key lost $lost" else null
            }
            assertEquals(emptyList(), faults)
        }
    }
}
