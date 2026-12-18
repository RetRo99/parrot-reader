package com.retro99.reader.ui.reader

import com.retro99.reader.ui.reader.saved.MarkSelectors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** QA-BUG-0347: a search hit on a repeated paragraph carries the path of its own paragraph. */
class SearchHitSelectorsTest {
    private fun hit(index: Int, progression: Double, href: String = "ch1.xhtml") = ReaderSearchResult(
        href = href, type = "application/xhtml+xml", title = null, progression = progression, position = null, totalProgression = null,
        before = "the refrain, ", match = "twice", after = ".", index = index,
        locatorJson = """{"href":"$href","type":"application/xhtml+xml","locations":{"progression":$progression,"position":4},"text":{"before":"the refrain, ","highlight":"twice","after":"."}}""",
    )

    private fun selectorOf(hit: ReaderSearchResult) =
        Json.parseToJsonElement(hit.locatorJson).jsonObject["locations"]!!.jsonObject["cssSelector"]?.jsonPrimitive?.content

    @Test
    fun `a hit measured in its paragraph gets the path in its locator and keeps the rest of it`() {
        val selectors = MarkSelectors()
        val hits = listOf(hit(0, 0.2), hit(1, 0.8))
        selectors.remeasure(listOfNotNull(hits[1].asMark()), mapOf(hits[1].asMark()!!.id to "body > p:nth-child(150)"))

        val applied = hits.withSelectors(selectors)

        assertNull(selectorOf(applied[0]))
        assertSame(hits[0], applied[0])
        assertEquals("body > p:nth-child(150)", selectorOf(applied[1]))
        val locator = Json.parseToJsonElement(applied[1].locatorJson).jsonObject
        assertEquals("0.8", locator["locations"]!!.jsonObject["progression"]!!.jsonPrimitive.content)
        assertEquals("twice", locator["text"]!!.jsonObject["highlight"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a path is not carried over to another hit with the same number in a later search`() {
        val selectors = MarkSelectors()
        val first = hit(0, 0.2)
        selectors.remeasure(listOf(first.asMark()!!), mapOf(first.asMark()!!.id to "body > p:nth-child(2)"))

        val later = hit(0, 0.9)

        assertNull(selectorOf(listOf(later).withSelectors(selectors).single()))
    }

    @Test
    fun `a hit with no text is no mark and stays as it is`() {
        val empty = hit(0, 0.5).copy(match = null)
        assertNull(empty.asMark())
        assertSame(empty, listOf(empty).withSelectors(MarkSelectors()).single())
    }

    @Test
    fun `a locator that is not an object is left alone`() {
        val odd = hit(0, 0.5).copy(locatorJson = "[]")
        assertSame(odd, odd.withSelector("body > p"))
    }
}
