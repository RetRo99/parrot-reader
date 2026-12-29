@file:OptIn(InternalResourceApi::class)

package resources.translations

import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.LanguageQualifier
import org.jetbrains.compose.resources.ResourceItem

// The generated accessors (Res.string.x, Res.plurals.x) used to list one ResourceItem per language
// in code, 90,124 of them: about 5 MB of the web app's main .wasm (QA-BUG-NEW-release-1-0-0-3).
// translations/build.gradle.kts now rewrites every accessor to `translationItems(<index>)` and
// writes TranslationTables.kt: for each language one text with 7 characters per accessor, 4 for
// the offset and 3 for the size of the record in that language's .cvr file (base 64 digits,
// DIGITS below); size 0 means the language has no such string.

/** One language's record of one resource: where it lies in `values[-tag]/strings.commonMain.cvr`. */
internal class TranslationEntry(val tag: String, val offset: Long, val size: Long)

private const val DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
private const val OFFSET_WIDTH = 4
private const val SIZE_WIDTH = 3
internal const val TRANSLATION_RECORD_WIDTH = OFFSET_WIDTH + SIZE_WIDTH

private fun String.number(from: Int, width: Int): Long {
    var value = 0L
    for (i in from until from + width) value = value * 64 + DIGITS.indexOf(this[i])
    return value
}

/** The languages that have the resource with this index, the default language (tag "") included. */
internal fun translationEntries(index: Int): List<TranslationEntry> {
    val chunk = index / TRANSLATION_CHUNK
    val at = (index % TRANSLATION_CHUNK) * TRANSLATION_RECORD_WIDTH
    val entries = ArrayList<TranslationEntry>(translationLanguages.size)
    for (language in translationLanguages.indices) {
        val text = translationTables[language][chunk]
        val size = text.number(at + OFFSET_WIDTH, SIZE_WIDTH)
        if (size > 0) entries.add(TranslationEntry(translationLanguages[language], text.number(at, OFFSET_WIDTH), size))
    }
    return entries
}

internal fun translationItems(index: Int): Set<ResourceItem> = translationEntries(index).mapTo(LinkedHashSet()) {
    ResourceItem(
        if (it.tag.isEmpty()) emptySet() else setOf(LanguageQualifier(it.tag)),
        "${TRANSLATION_MD}values${if (it.tag.isEmpty()) "" else "-" + it.tag}/strings.commonMain.cvr",
        it.offset,
        it.size,
    )
}
