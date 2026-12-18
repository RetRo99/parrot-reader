package com.retro99.reader.ui.publication

import com.github.michaelbull.result.get
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.epub.api.FoundContents
import com.retro99.epub.api.FoundContentsMethod
import com.retro99.epub.implementation.EpubTextReaderImpl
import com.retro99.reader.ui.model.TocItemUiModel
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** toc-fallback on real EPUB files: good books keep their own list; the made-up owner-shaped book gets found chapters. */
class FoundContentsFixturesTest {

    private val root = File("../../..")
    private val reader = EpubTextReaderImpl(RecordingAnalytics())

    private class Counting(private val real: EpubContentsFinder) : EpubContentsFinder {
        var calls = 0
        override suspend fun findContents(filePath: String): AppResult<FoundContents?> = real.findContents(filePath).also { calls++ }
    }

    private suspend fun ownToc(file: File) =
        assertNotNull(reader.readTableOfContents(file.path).get(), file.path).map { TocItemUiModel(it.href, it.title) }

    @Test
    fun `public domain books with a good list keep it and the text is never searched`() = runTest {
        listOf(
            "feature/catalogue/ui/src/commonMain/composeResources/files/starter-library/frankenstein.epub",
            "feature/catalogue/ui/src/commonMain/composeResources/files/starter-library/pride-and-prejudice.epub",
            "docs/release-1.0/kosync-fixtures/pd-alice-epub2-ncx.epub",
        ).forEach { path ->
            val file = File(root, path)
            val own = ownToc(file)
            assertTrue(ownContentsAreUseful(own), path)
            val finder = Counting(reader)
            assertNull(foundContentsFor(own, file.path, assertNotNull(reader.readReadingOrderHrefs(file.path).get()), finder) { "Section $it" }, path)
            assertEquals(0, finder.calls, path)
        }
    }

    @Test
    fun `the made up book shaped like the owner's gets its parts and chapters`() = runTest {
        val file = File(root, "docs/manual-qa-evidence/2026-11-28/toc-fallback/fixture/made-up-lanterns.epub")
        val own = ownToc(file)
        assertEquals(listOf("Start"), own.map { it.title })
        assertFalse(ownContentsAreUseful(own))
        val items = assertNotNull(foundContentsFor(own, file.path, assertNotNull(reader.readReadingOrderHrefs(file.path).get()), reader) { "Section $it" })
        assertEquals(FoundContentsMethod.CHAPTER_LINES, reader.findContents(file.path).get()?.method)
        val parts = items.filter { it.title.startsWith("Part ") }
        assertEquals(
            listOf(
                "Part One: Quiet Rivers and Copper Lanterns",
                "Part Two: Notes on Walnut Orchards",
                "Part Three: A Season of Marble Pigeons",
                "Part Four: Harbour Lights: The Long Walk Past the Velvet Meadow",
            ),
            parts.map { it.title },
        )
        assertEquals(listOf(3, 6, 12, 9), items.chaptersUnderEachPart())
        assertEquals("Preface to the Invented Edition", items.first().title)
        assertTrue(items.none { it.href.startsWith("titlepage") })
        assertTrue(items.filter { it.level == 1 }.all { Regex("""^\d+\. """).containsMatchIn(it.title) })
    }

    private fun List<TocItemUiModel>.chaptersUnderEachPart(): List<Int> {
        val counts = mutableListOf<Int>()
        forEach { item -> if (item.title.startsWith("Part ")) counts += 0 else if (item.level == 1) counts[counts.lastIndex]++ }
        return counts
    }
}
