package com.retro99.epub.implementation.xpointer

import com.retro99.epub.api.XPointerRung
import com.retro99.epub.api.parseKoXPointer
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** R3 step 4: characters off, for every real KOReader pointer in the fixtures. Prints the table (see NOTES) and fails on any miss. */
class XPointerAccuracyTest {

    @Test
    fun `fixture pointers land exactly after XPointer to Parrot to XPointer and against the fixture's own character count`() = runTest {
        var rows = 0
        kosyncFixtureBooks.forEach { book ->
            val engine = engineFor(book)
            val dom = book.targets.associate { it.href to buildChapterDom(book.files.getValue("OEBPS/${it.href}")) }
            book.targets.forEach { target ->
                val place = engine.toParrot(target.xpointer, null).place!!
                val chapter = dom.getValue(target.href)
                fun charOf(pointer: String) = chapter.locate(parseKoXPointer(pointer)!!).char
                val chars = charOf(target.xpointer)
                val viaQuote = engine.fromParrot(place.href, place.progression, place.quote)!!
                val viaShare = engine.fromParrot(place.href, place.progression, null)!!
                val offQuote = abs(charOf(viaQuote.xpointer.toString()) - target.charsBefore)
                val offShare = abs(charOf(viaShare.xpointer.toString()) - target.charsBefore)
                val offFixture = abs(chars - target.charsBefore)
                println(
                    "ACCURACY ${book.name} | ${target.xpointer} | rung=${XPointerRung.Full} | fixtureOff=$offFixture | " +
                        "viaQuote=${if (viaQuote.xpointer.toString() == target.xpointer) "identical" else "differs"} off=$offQuote | " +
                        "viaProgression=${if (viaShare.xpointer.toString() == target.xpointer) "identical" else "differs"} off=$offShare",
                )
                assertEquals(0, offFixture, target.xpointer)
                assertEquals(0, offQuote, target.xpointer)
                assertEquals(0, offShare, target.xpointer)
                rows++
            }
            book.pageTops.forEach { (pointer, _) ->
                val placed = engine.toParrot(pointer, null)
                val place = placed.place!!
                val viaQuote = engine.fromParrot(place.href, place.progression, place.quote)!!
                val viaShare = engine.fromParrot(place.href, place.progression, null)!!
                suspend fun back(p: String) = engine.toParrot(p, null).place!!.progression
                println(
                    "PAGETOP ${book.name} | $pointer | rung=${placed.rung} | " +
                        "viaQuote=${if (viaQuote.xpointer.toString() == pointer) "identical" else "differs:${viaQuote.xpointer}"} | " +
                        "viaProgression=${if (viaShare.xpointer.toString() == pointer) "identical" else "differs:${viaShare.xpointer}"}",
                )
                assertEquals(place.progression, back(viaQuote.xpointer.toString()), 0.0, pointer)
                assertEquals(place.progression, back(viaShare.xpointer.toString()), 0.0, pointer)
                rows++
            }
        }
        assertTrue(rows >= 40, "rows: $rows")
    }
}
