@file:OptIn(org.jetbrains.compose.resources.InternalResourceApi::class)

package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.compose.resources.LanguageQualifier
import org.jetbrains.compose.resources.Resource
import resources.translations.Res
import resources.translations.TRANSLATION_MD
import resources.translations.allPluralStringResources
import resources.translations.allStringArrayResources
import resources.translations.allStringResources
import resources.translations.translationLanguages
import resources.translations.translationTables

/**
 * The generated accessors carry no per-language ResourceItem in code any more (translations/build.gradle.kts):
 * the offsets and sizes sit in tables. Every language's record must still be found where the .cvr file has it.
 */
class TranslationItemsTest {
    private val prepared = File("build/generated/compose/resourceGenerator/preparedResources/commonMain/composeResources")
    private val items = Resource::class.java.declaredMethods.single { it.name.startsWith("getItems") }.apply { isAccessible = true }

    /** "type|key" to (language tag, path, offset, size) for every record of every .cvr file: the truth. */
    private fun records(): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        for (dir in prepared.listFiles { it.isDirectory && it.name.startsWith("values") }!!) {
            val tag = dir.name.removePrefix("values").removePrefix("-")
            val bytes = File(dir, "strings.commonMain.cvr").readBytes()
            var start = 0
            while (start < bytes.size) {
                var end = start
                while (end < bytes.size && bytes[end] != '\n'.code.toByte()) end++
                val line = String(bytes, start, end - start, Charsets.UTF_8)
                val type = line.substringBefore('|')
                if (type != "version:0") {
                    val key = line.split('|')[1]
                    out.getOrPut("$type|$key") { mutableSetOf() }.add("$tag $TRANSLATION_MD${dir.name}/strings.commonMain.cvr $start ${end - start}")
                }
                start = end + 1
            }
        }
        return out
    }

    /** The same notation for what the accessor holds (ResourceItem's fields are internal: read by reflection). */
    private fun held(resource: Resource): Set<String> {
        @Suppress("UNCHECKED_CAST")
        val set = items.invoke(resource) as Set<Any>
        return set.map { item ->
            fun field(name: String) = item.javaClass.declaredMethods.single { it.name.startsWith("get$name") }.invoke(item)
            val tag = (field("Qualifiers") as Set<*>).joinToString("") { (it as LanguageQualifier).language }
            "$tag ${field("Path")} ${field("Offset")} ${field("Size")}"
        }.toSet()
    }

    @Test
    fun everyLanguageRecordIsWhereTheCvrFileHasIt() {
        val truth = records()
        val all = Res.allStringResources.mapKeys { "string|${it.key}" } +
            Res.allPluralStringResources.mapKeys { "plurals|${it.key}" } +
            Res.allStringArrayResources.mapKeys { "string-array|${it.key}" }
        assertTrue(all.size > 4000, "the accessors are all there: ${all.size}")
        assertEquals(truth.keys, all.keys, "a resource without an accessor, or the other way round")
        val wrong = all.filter { (key, resource) -> held(resource) != truth.getValue(key) }.keys.sorted()
        assertEquals(emptyList(), wrong.take(10), "resources whose languages, offsets or sizes differ from the .cvr files (${wrong.size})")
        assertEquals(21, translationLanguages.size)
        assertEquals(translationLanguages.size, translationTables.size)
    }
}
