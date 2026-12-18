package com.retro99.onboarding.domain

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class VariantAssignmentTest {
    @Test
    fun `the hash matches the published FNV-1a test vectors`() {
        assertEquals(0x811C9DC5L, VariantAssignment.hash(""))
        assertEquals(0xE40C292CL, VariantAssignment.hash("a"))
        assertEquals(0xBF9CF968L, VariantAssignment.hash("foobar"))
    }

    @Test
    fun `the hash reads UTF-8 bytes`() {
        // "é" is the two bytes C3 A9: 0x811C9DC5 ^ 0xC3 * 0x01000193, then ^ 0xA9 * 0x01000193 (mod 2^32).
        var h = 0x811C9DC5L
        for (b in intArrayOf(0xC3, 0xA9)) h = ((h xor b.toLong()) * 0x01000193L) and 0xFFFFFFFFL
        assertEquals(h, VariantAssignment.hash("é"))
    }

    @Test
    fun `the same install gets the same variant every time`() {
        repeat(50) { assertEquals(VariantAssignment.assign("install-abc"), VariantAssignment.assign("install-abc")) }
    }

    @Test
    fun `every install gets Frankenstein and the dev override is the same book`() {
        listOf("a", "foobar", "", "user-1").forEach { assertEquals(Variant.Fr, VariantAssignment.assign(it), it) }
        assertEquals(Variant.Fr, VariantAssignment.assign("a", override = Variant.Fr))
    }

    @Test
    fun `a saved setup that named another starter book reads as Frankenstein`() {
        listOf("pp", "md", "je", "fr").forEach { assertEquals(Variant.Fr, Variant.fromId(it), it) }
        assertEquals(null, Variant.fromId("xx"))
        assertEquals(null, Variant.fromId(null))
        assertEquals(listOf(Variant.Fr), Variant.entries)
    }

    @Test
    fun `new install ids are long and differ`() {
        val random = Random(1)
        val a = VariantAssignment.newInstallId(random)
        val b = VariantAssignment.newInstallId(random)
        assertEquals(32, a.length)
        assertNotEquals(a, b)
    }
}

class StarterBooksTest {
    @Test
    fun `onboarding offers Frankenstein and only Frankenstein`() {
        assertEquals(listOf(Variant.Fr), StarterBooks.all.map { it.variant })
        assertEquals(listOf("Frankenstein"), StarterBooks.all.map { it.title })
    }

    @Test
    fun `each book has the fields spec six asks for`() {
        StarterBooks.all.forEach { b ->
            assertTrue(b.title.isNotBlank() && b.author.isNotBlank() && b.where.isNotBlank() && b.sizeLabel.isNotBlank(), b.id)
            assertTrue(b.text.size in 2..3, "${b.id} has ${b.text.size} sentences")
            assertTrue(b.coverIndex in 1..4, b.id)
        }
    }

    @Test
    fun `the voice step passage is the first two sentences of Letter 1`() {
        val book = StarterBooks.of(Variant.Fr)
        assertEquals(2, book.text.size)
        assertTrue(book.text[0].startsWith("You will rejoice to hear"))
        assertTrue(book.text[1].startsWith("I arrived here yesterday"))
        assertEquals("frankenstein.epub", Variant.Fr.starterFile())
    }
}
