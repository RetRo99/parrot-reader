package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

/** QA-BUG-0425: the book page's "N chapters" has a singular in every language ("1 chapters" was shown). */
class ChapterCountPluralsTest {
    private val locales = listOf("values") + translatedLanguages.map { "values-$it" }

    @Test
    fun `the chapter count has a singular and a plural in every language`() {
        for (locale in locales) {
            val xml = File("src/commonMain/composeResources/$locale/strings.xml").readText()
            val body = Regex("""<plurals name="book_detail_chapters"[^>]*>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL)
                .find(xml)?.groupValues?.get(1)
            assertNotNull(body, "$locale has no plurals book_detail_chapters")
            val one = Regex("""<item quantity="one">(.*?)</item>""").find(body)?.groupValues?.get(1)
            val other = Regex("""<item quantity="other">(.*?)</item>""").find(body)?.groupValues?.get(1)
            assertNotNull(one, "$locale has no singular")
            assertNotNull(other, "$locale has no plural")
            // Some languages use the same word after 1 and after 5: German "Kapitel", Hungarian "fejezet".
            if (locale.removePrefix("values-") !in chapterReadsTheSameForOneAndMany) assertNotEquals(one, other, "$locale: singular and plural read the same")
            assertEquals(true, "%1\$d" in one && "%1\$d" in other, "$locale: the count is missing")
        }
    }
}
