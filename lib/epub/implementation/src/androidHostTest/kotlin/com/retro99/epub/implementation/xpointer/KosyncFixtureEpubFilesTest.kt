package com.retro99.epub.implementation.xpointer

import com.github.michaelbull.result.get
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.epub.api.XPointerRung
import com.retro99.epub.implementation.EpubTextReaderImpl
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The converter on the real fixture `.epub` files of R1/R1b in docs/, through the real ZIP reader (the embedded test data is a copy of them). */
class KosyncFixtureEpubFilesTest {

    private val folder = File("../../../docs/release-1.0/kosync-fixtures")
    private val converter = EpubXPointerConverterImpl(EpubTextReaderImpl(RecordingAnalytics()))

    @Test
    fun `every real KOReader pointer in the fixtures resolves in full and comes back as itself from the real files`() = runTest {
        var checked = 0
        kosyncFixtureBooks.forEach { book ->
            val file = File(folder, book.name)
            assertTrue(file.exists(), file.absolutePath)
            val pointers = book.targets.map { it.xpointer } + book.pageTops.map { it.first }
            pointers.forEach { pointer ->
                val result = assertNotNull(converter.toParrot(file.path, pointer, null).get(), pointer)
                val place = assertNotNull(result.place, pointer)
                assertEquals(XPointerRung.Full, result.rung, pointer)
                val back = assertNotNull(converter.fromParrot(file.path, place.href, place.progression, place.quote).get(), pointer)
                val again = assertNotNull(converter.toParrot(file.path, back.xpointer.toString(), null).get()?.place, pointer)
                assertEquals(place.progression, again.progression, 1e-12, pointer)
                checked++
            }
        }
        assertTrue(checked > 40, "checked $checked")
    }
}
