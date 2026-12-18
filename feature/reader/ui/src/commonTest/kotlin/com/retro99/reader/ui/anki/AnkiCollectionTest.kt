package com.retro99.reader.ui.anki

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class AnkiCollectionTest {

    private fun note(
        front: String = "mouse",
        audio: String? = "parrot-0123456789abcdef.m4a",
        deck: String = "The Book",
        seed: String = "The Book\nmouse\nThe mice ran.",
        deckKey: String = deck,
    ) = AnkiNote(seed, deckKey, deck, front, "(noun) a small rodent", "The mice ran.", "The Book", audio, front)

    @Test
    fun `a note holds Front Back Sentence Book and SentenceAudio in that order`() {
        val row = AnkiCollection.build(listOf(note()), 1_700_000_000_000L).notes.single()
        assertEquals(
            listOf("mouse", "(noun) a small rodent", "The mice ran.", "The Book", "[sound:parrot-0123456789abcdef.m4a]"),
            row.fields.split(AnkiCollection.FIELD_SEPARATOR),
        )
        assertEquals(listOf("Front", "Back", "Sentence", "Book", "SentenceAudio"), AnkiCollection.FIELD_NAMES)
    }

    @Test
    fun `a word without a sentence has an empty audio field and no sound tag anywhere`() {
        val collection = AnkiCollection.build(listOf(note(audio = null)), 1_700_000_000_000L)
        assertEquals("", collection.notes.single().fields.split(AnkiCollection.FIELD_SEPARATOR).last())
        assertFalse("[sound:" in collection.notes.single().fields)
    }

    @Test
    fun `a card is made for every note in the notes deck with ascending ids`() {
        val collection = AnkiCollection.build(listOf(note("a"), note("b", deck = "Other")), 1_700_000_000_000L)
        assertEquals(collection.notes.map { it.id }, collection.cards.map { it.noteId })
        assertEquals(listOf(1_700_000_000_000L, 1_700_000_000_001L), collection.notes.map { it.id })
        assertNotEquals(collection.cards[0].deckId, collection.cards[1].deckId)
        assertEquals(listOf(1, 2), collection.cards.map { it.due })
        val decks = Json.parseToJsonElement(collection.decks).jsonObject
        assertEquals("Parrot::The Book", decks.getValue(collection.cards[0].deckId.toString()).jsonObject.getValue("name").jsonPrimitive.content)
        assertTrue("1" in decks, "the Default deck always exists")
    }

    @Test
    fun `a book title with the deck separator cannot make a sub deck`() {
        val collection = AnkiCollection.build(listOf(note(deck = "A::B")), 1_700_000_000_000L)
        val names = Json.parseToJsonElement(collection.decks).jsonObject.values.map { it.jsonObject.getValue("name").jsonPrimitive.content }
        assertTrue("Parrot::A:B" in names, "got $names")
    }

    @Test
    fun `a book with a blank title gets a named deck and never an empty sub deck`() {
        for (blank in listOf("", "   ", "\n")) {
            val collection = AnkiCollection.build(listOf(note(deck = blank)), 1_700_000_000_000L)
            val names = Json.parseToJsonElement(collection.decks).jsonObject.values.map { it.jsonObject.getValue("name").jsonPrimitive.content }
            assertTrue("Parrot::Untitled" in names, "got $names for '$blank'")
            assertTrue(names.none { it.endsWith("::") }, "got $names")
        }
    }

    @Test
    fun `a deck is the book by its key and keeps its id when the title changes`() {
        val a = AnkiCollection.build(listOf(note(deck = "Moby Dick", deckKey = "library:7")), 1L)
        val b = AnkiCollection.build(listOf(note(deck = "Moby-Dick", deckKey = "library:7")), 2L)
        val other = AnkiCollection.build(listOf(note(deck = "Moby Dick", deckKey = "library:8")), 3L)
        assertEquals(a.cards.single().deckId, b.cards.single().deckId)
        assertNotEquals(a.cards.single().deckId, other.cards.single().deckId)
    }

    @Test
    fun `the guid is the same for the same word in every export and differs between words`() {
        val a = AnkiCollection.guid("The Book\nmouse\nThe mice ran.")
        assertEquals(a, AnkiCollection.guid("The Book\nmouse\nThe mice ran."))
        assertNotEquals(a, AnkiCollection.guid("The Book\nmouse\nAnother."))
        assertTrue(a.isNotEmpty() && a.all { it in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!#$%&()*+,-./:;<=>?@[]^_`{|}~" })
        val first = AnkiCollection.build(listOf(note()), 1_700_000_000_000L).notes.single()
        val later = AnkiCollection.build(listOf(note()), 1_800_000_000_000L).notes.single()
        assertEquals(first.guid, later.guid)
        assertNotEquals(first.id, later.id)
    }

    @Test
    fun `the checksum is the first four bytes of the SHA-1 of the sort field`() {
        // sha1("hello") = aaf4c61ddcc5e8a2dabede0f3b482cd9aea9434d
        assertEquals(0xaaf4c61dL, AnkiCollection.checksum("hello"))
    }

    @Test
    fun `the note type has the five fields and one template with the word on the front`() {
        val models = Json.parseToJsonElement(AnkiCollection.build(listOf(note()), 1L).models).jsonObject
        val model = models.getValue(AnkiCollection.MODEL_ID.toString()).jsonObject
        assertEquals(AnkiCollection.FIELD_NAMES, model.getValue("flds").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content })
        assertEquals(listOf(0, 1, 2, 3, 4), model.getValue("flds").jsonArray.map { it.jsonObject.getValue("ord").jsonPrimitive.int })
        val templates = model.getValue("tmpls").jsonArray
        assertEquals(1, templates.size)
        val template = templates.single().jsonObject
        assertEquals("<div class=\"word\">{{Front}}</div>", template.getValue("qfmt").jsonPrimitive.content)
        val answer = template.getValue("afmt").jsonPrimitive.content
        listOf("{{FrontSide}}", "{{Back}}", "{{Sentence}}", "{{SentenceAudio}}", "{{Book}}").forEach { assertTrue(it in answer, "$it missing in $answer") }
        assertEquals(0, model.getValue("type").jsonPrimitive.int)
    }

    @Test
    fun `the note type id and its modified time never change between exports`() {
        val one = AnkiCollection.build(listOf(note()), 1_700_000_000_000L).models
        val two = AnkiCollection.build(listOf(note()), 1_900_000_000_000L).models
        assertEquals(one, two)
    }

    @Test
    fun `the collection configuration is valid JSON Anki reads`() {
        val collection = AnkiCollection.build(listOf(note()), 1_700_000_000_000L)
        listOf(collection.conf, collection.models, collection.decks, collection.dconf).forEach {
            assertTrue(Json.parseToJsonElement(it) is JsonObject)
        }
        assertEquals(AnkiCollection.MODEL_ID.toString(), Json.parseToJsonElement(collection.conf).jsonObject.getValue("curModel").jsonPrimitive.content)
        assertTrue(Json.parseToJsonElement(collection.dconf).jsonObject.getValue("1").jsonObject.getValue("autoplay").jsonPrimitive.content == "true")
        assertTrue(collection.createdSeconds % 86_400 == 0L)
    }

    @Test
    fun `tags mark the notes as from Parrot`() {
        assertEquals(" parrot ", AnkiCollection.build(listOf(note()), 1L).notes.single().tags)
    }

    @Test
    fun `fields that are HTML escaped stay the same text as the text file columns`() {
        val word = ankiWord("a<b & \"c\"", sentence = "say \"hi\"\t<i>x</i>\nnext", back = "tab\there")
        val built = AnkiCollection.build(
            listOf(AnkiNote("seed", "B", "B", word.front, word.back, word.sentence, word.bookTitle, null, word.headword)),
            1L,
        ).notes.single().fields.split(AnkiCollection.FIELD_SEPARATOR)
        assertEquals("a&lt;b &amp; &quot;c&quot;", built[0])
        assertEquals("tab here", built[1])
        assertEquals("say &quot;hi&quot; &lt;i&gt;x&lt;/i&gt;<br>next", built[2])
        assertFalse(built.take(4).any { '\t' in it || '\n' in it })
        // The sort field is the plain word, as Anki strips HTML for it.
        assertEquals("a<b & \"c\"", AnkiCollection.build(listOf(AnkiNote("s", "B", "B", word.front, word.back, word.sentence, word.bookTitle, null, word.headword)), 1L).notes.single().sortField)
    }
}
