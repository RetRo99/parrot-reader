package com.retro99.reader.domain.cast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Two people are never one voice: what the name finder may and may not fold together. Each case is a mistake measured on the corpus. */
class CastNameClusterTest {
    private fun people(text: String) = CastNameFinder.find(text).first
    private fun List<CastCharacter>.of(alias: String) = filter { alias in it.aliases }
    private fun many(s: String) = buildString { repeat(5) { append(s).append(' ') } }

    @Test fun `a bare family name shared by Mr and Mrs is the man and his wife stays her own person`() {
        val found = people(many("Then Mrs. Sowerberry looked at Oliver, and Mrs. Sowerberry sat down. “Well,” said Mrs. Sowerberry. Mr. Sowerberry came in. “Dear,” said Sowerberry."))
        val mrs = found.of("Mrs. Sowerberry").single()
        assertFalse("Sowerberry" in mrs.aliases, found.toString())
        assertEquals(setOf("Mr. Sowerberry", "Sowerberry"), found.of("Sowerberry").single().aliases)
        assertEquals(CastGender.Male, found.of("Sowerberry").single().gender)
    }

    @Test fun `a bare family name the book uses for a man is not the lady of that name`() {
        val found = people(many("Then Archer looked up and he smiled. Archer rose, and he bowed to them. “Yes,” said Archer, and he sat down. “Newland!” said Mrs. Archer."))
        assertEquals(2, found.size, found.toString())
        assertEquals(setOf("Archer"), found.of("Archer").single().aliases)
        assertEquals(setOf("Mrs. Archer"), found.of("Mrs. Archer").single().aliases)
    }

    @Test fun `a first name with a title is still the person of that first name`() {
        val found = people(many("Then Elizabeth looked up and she smiled. “Yes,” said Elizabeth, and she sat down. “Miss Elizabeth!” said Lizzy to Jane."))
        assertEquals(setOf("Elizabeth", "Miss Elizabeth", "Lizzy"), found.of("Elizabeth").single().aliases)
    }

    @Test fun `two people with one first name stay two and the bare first name belongs to nobody`() {
        val found = people(many("Then Charles Musgrove came in with Mary. “Well,” said Charles Musgrove. “No,” said Charles Hayter to Mary. “Oh,” said Charles."))
        assertEquals(setOf("Charles Musgrove"), found.of("Charles Musgrove").single().aliases)
        assertEquals(setOf("Charles Hayter"), found.of("Charles Hayter").single().aliases)
        assertTrue(found.of("Charles").isEmpty(), found.toString())
    }

    @Test fun `a knight and a namesake with another family name are two people`() {
        val found = people(many("Then Sir John laughed at Elinor. “Come,” said Sir John. Sir John Middleton was kind to Elinor. “No,” said John Dashwood to Elinor."))
        assertFalse("John Dashwood" in found.of("Sir John").single().aliases, found.toString())
        assertEquals(setOf("Sir John", "Sir John Middleton"), found.of("Sir John").single().aliases)
        assertEquals(1, found.of("John Dashwood").size)
    }

    @Test fun `a father called Sir Thomas and a son called Tom are two people`() {
        val found = people(many("Then Sir Thomas looked at Fanny. “Well,” said Sir Thomas. Then Tom laughed at Fanny. “Oh,” said Tom."))
        assertEquals(setOf("Sir Thomas"), found.of("Sir Thomas").single().aliases)
        assertEquals(setOf("Tom"), found.of("Tom").single().aliases)
    }

    @Test fun `Madame is a title and two ladies called Madame are two people`() {
        val found = people(many("Then Madame Olenska looked at Archer. “Well,” said Madame Olenska. Then Madame Lecomte looked at Archer. “Oh,” said Madame Lecomte."))
        assertEquals(setOf("Madame Olenska"), found.of("Madame Olenska").single().aliases)
        assertEquals(setOf("Madame Lecomte"), found.of("Madame Lecomte").single().aliases)
        assertEquals(CastGender.Female, found.of("Madame Olenska").single().gender)
    }

    @Test fun `a name with van der in it is one name and husband and wife are two people`() {
        val found = people(many("Then Mr. van der Luyden looked at Archer. “Well,” said Mr. van der Luyden. “Oh,” said Mrs. van der Luyden to Archer."))
        assertEquals(setOf("Mr. van der Luyden"), found.of("Mr. van der Luyden").single().aliases)
        assertEquals(setOf("Mrs. van der Luyden"), found.of("Mrs. van der Luyden").single().aliases)
    }

    @Test fun `a bare family name of two ladies belongs to nobody`() {
        val found = people(many("Then Miss Morland looked at Henry. “Well,” said Miss Morland. “Oh,” said Mrs. Morland to Henry. “Ha,” said Morland."))
        assertTrue(found.of("Morland").isEmpty(), found.toString())
        assertEquals(1, found.of("Miss Morland").size)
        assertEquals(1, found.of("Mrs. Morland").size)
    }
}
