package com.retro99.epub.implementation.xpointer

import com.retro99.epub.api.KoStep
import com.retro99.epub.api.KoText
import com.retro99.epub.api.KoXPointer
import com.retro99.epub.api.parseKoXPointer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KoXPointerTest {

    @Test
    fun `parses the omitted-index form KOReader writes`() {
        val parsed = parseKoXPointer("/body/DocFragment[2]/body/div/div[1]/p[1]/text()[2].1")

        assertEquals(
            KoXPointer(2, listOf(KoStep("div"), KoStep("div", 1), KoStep("p", 1)), KoText(2), 1),
            parsed,
        )
    }

    @Test
    fun `parses the explicit index form KOReader accepts`() {
        val parsed = parseKoXPointer("/body[1]/DocFragment[2]/body[1]/div[1]/div[1]/p[1]/text()[1].0")

        assertEquals(
            KoXPointer(2, listOf(KoStep("div", 1), KoStep("div", 1), KoStep("p", 1)), KoText(1), 0),
            parsed,
        )
    }

    @Test
    fun `a single-spine book has no DocFragment index`() {
        val parsed = parseKoXPointer("/body/DocFragment/body/div/h1/text().0")

        assertEquals(KoXPointer(null, listOf(KoStep("div"), KoStep("h1")), KoText(null), 0), parsed)
    }

    @Test
    fun `parses text without an index and an inline element above it`() {
        val parsed = parseKoXPointer("/body/DocFragment[3]/body/div/div/div/p/b/i/text().4")

        assertEquals(KoXPointer(3, listOf("div", "div", "div", "p", "b", "i").map { KoStep(it) }, KoText(null), 4), parsed)
    }

    @Test
    fun `parses an element pointer with an offset and no text step`() {
        val parsed = parseKoXPointer("/body/DocFragment[1]/body/div/img.0")

        assertEquals(KoXPointer(1, listOf(KoStep("div"), KoStep("img")), null, 0), parsed)
    }

    @Test
    fun `parses the fragment start forms`() {
        assertEquals(KoXPointer(3, hasBody = false, offset = 0), parseKoXPointer("/body/DocFragment[3].0"))
        assertEquals(KoXPointer(3), parseKoXPointer("/body/DocFragment[3]/body"))
    }

    @Test
    fun `rejects strings that are not a DocFragment pointer`() {
        listOf(
            "", "/", "body/DocFragment[1]/body", "/html/body/p", "/body/DocFragment[0]/body", "/body/DocFragment[x]/body",
            "/body/DocFragment[1]/body/p[0]", "/body/DocFragment[1]/body/p/text()/b", "/body/DocFragment[1]/body/p.x",
            "/body/DocFragment[1]/p", "/body/DocFragment[1]/body/p[2", "42", "/body/DocFragment[1]/body//p",
        ).forEach { value -> assertNull(parseKoXPointer(value), "should reject '$value'") }
    }

    @Test
    fun `writes the omitted form from the fields and parses its own output`() {
        val pointer = KoXPointer(2, listOf(KoStep("div"), KoStep("p", 3), KoStep("em")), KoText(2), 45)

        assertEquals("/body/DocFragment[2]/body/div/p[3]/em/text()[2].45", pointer.toString())
        assertEquals(pointer, parseKoXPointer(pointer.toString()))
    }

    @Test
    fun `every fixture pointer survives parse and write unchanged`() {
        val strings = kosyncFixtureBooks.flatMap { book ->
            book.targets.map { it.xpointer } + book.pageTops.map { it.first }
        }

        strings.forEach { value -> assertEquals(value, parseKoXPointer(value)?.toString(), value) }
    }

    @Test
    fun `every fixture explicit form parses to the same place as the omitted form`() {
        kosyncFixtureBooks.flatMap { it.targets }.forEach { target ->
            val omitted = parseKoXPointer(target.xpointer)!!
            val explicit = parseKoXPointer(target.explicitForm)!!

            assertEquals(omitted.fragment, explicit.fragment, target.explicitForm)
            assertEquals(omitted.elements.map { it.name }, explicit.elements.map { it.name }, target.explicitForm)
            // p[1] and p are the same step: an omitted index is 1, and the explicit form writes every index
            assertEquals(omitted.elements.map { it.index ?: 1 }, explicit.elements.map { it.index }, target.explicitForm)
            assertEquals(omitted.text != null, explicit.text != null, target.explicitForm)
            assertEquals(omitted.text?.let { it.index ?: 1 }, explicit.text?.index, target.explicitForm)
            assertEquals(omitted.offset, explicit.offset, target.explicitForm)
        }
    }

    @Test
    fun `chapter start pointer writes with the body step`() {
        assertEquals("/body/DocFragment[7]/body", KoXPointer(7).toString())
        assertEquals("/body/DocFragment/body", KoXPointer(null).toString())
    }
}
