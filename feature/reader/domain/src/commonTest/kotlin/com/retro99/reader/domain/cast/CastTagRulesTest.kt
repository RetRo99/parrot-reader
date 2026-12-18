package com.retro99.reader.domain.cast

import kotlin.test.Test
import kotlin.test.assertEquals

/** Step 1 of feat-cast-attr: explicit name tags in every position and form. Small passages, one rule each. */
class CastTagRulesTest {
    internal val bennet = CastCharacter(1, "Mr. Bennet", setOf("Mr. Bennet"), CastGender.Male)
    internal val mrs = CastCharacter(2, "Mrs. Bennet", setOf("Mrs. Bennet"), CastGender.Female)
    internal val elizabeth = CastCharacter(3, "Elizabeth", setOf("Elizabeth", "Lizzy", "Eliza", "Miss Elizabeth"), CastGender.Female)
    internal val jane = CastCharacter(4, "Jane", setOf("Jane", "Miss Bennet"), CastGender.Female)
    internal val darcy = CastCharacter(5, "Mr. Darcy", setOf("Mr. Darcy", "Darcy"), CastGender.Male)
    internal val bingley = CastCharacter(6, "Mr. Bingley", setOf("Mr. Bingley", "Bingley"), CastGender.Male)
    internal val everyone = listOf(bennet, mrs, elizabeth, jane, darcy, bingley)

    /** Who each quote of [text] is given to by the rules (name, or null). Paragraphs are blank-line separated. */
    internal fun speakers(text: String, rules: SpeechTagRules = SpeechTagRules()): List<String?> {
        val chapter = CastChapter(text, CastQuoteFinder.find(text), everyone, CastMentionFinder.find(text, everyone))
        val answers = rules.attributeNow(chapter)
        return chapter.quotes.indices.map { i -> answers[i]?.let { id -> everyone.first { it.id == id }.name } }
    }

    /** Every answer the rules have, the ones too unsure to voice included. */
    private fun found(text: String) = speakers(text, SpeechTagRules(minConfidence = 0.0))

    // Round 2: these three tags are read right, but on 20 novels with strict scoring they were seen too few times or were too often
    // wrong to be shown 90 percent sure (51 of 52, 78 of 94, 107 of 133), so the quote keeps the dialogue voice.
    @Test fun `a name in the paragraph before that ends in a comma is read but not yet voiced`() {
        val text = "After listening one morning to their effusions, Mr. Bennet coolly observed,\n\n\"From all that I can collect, you are silly.\""
        assertEquals(listOf("Mr. Bennet"), found(text))
        assertEquals(listOf<String?>(null), speakers(text))
    }

    @Test fun `a name in the paragraph before that ends in a colon is read but not yet voiced`() {
        assertEquals(listOf("Mr. Darcy"), found("Mr. Darcy answered at last:\n\n\"I have no objection.\""))
        assertEquals(listOf<String?>(null), speakers("Mr. Darcy answered at last:\n\n\"I have no objection.\""))
    }

    @Test fun `a quote beside one whose tag is unsure is not voiced either`() {
        assertEquals(listOf<String?>(null, null), speakers("Mr. Darcy, who could by no means wish it, immediately said, \"Is there not danger?\" He sat. \"Is there?\""))
        assertEquals(listOf("Mr. Darcy", "Mr. Darcy"), found("Mr. Darcy, who could by no means wish it, immediately said, \"Is there not danger?\" He sat. \"Is there?\""))
        assertEquals(listOf("Jane", "Jane"), speakers("\"Is there not danger?\" said Jane. She sat. \"Is there?\""))
    }

    @Test fun `the speaker is the one who asks and not the one asked`() {
        assertEquals(listOf("Jane"), speakers("Jane asked Elizabeth, \"Will you come?\""))
        assertEquals(listOf("Jane"), speakers("\"Will you come?\" Jane asked Elizabeth."))
    }

    @Test fun `a clause between the name and the verb keeps the speaker but is not yet voiced`() {
        val text = "Mr. Bennet, who could by no means wish for so speedy a return, immediately said, \"Is there not danger?\""
        assertEquals(listOf("Mr. Bennet"), found(text))
        assertEquals(listOf<String?>(null), speakers(text))
    }

    @Test fun `a verb before the name tags the quote and the name after to is the one spoken to`() {
        assertEquals(listOf("Mr. Darcy"), speakers("\"Come in,\" said Mr. Darcy to Elizabeth."))
        assertEquals(listOf("Elizabeth"), speakers("\"Come in,\" said Elizabeth to Mr. Darcy."))
    }

    @Test fun `go on and cry out are speech verbs`() {
        assertEquals(listOf("Elizabeth", "Elizabeth"), speakers("\"Yes,\" Elizabeth went on, \"I know it.\""))
        assertEquals(listOf("Jane"), speakers("\"Stop!\" cried out Jane."))
    }

    @Test fun `a title name and a pet name tag their person`() {
        assertEquals(listOf("Jane"), speakers("\"Never,\" said Miss Bennet."))
        assertEquals(listOf("Elizabeth"), speakers("\"Never,\" said Lizzy."))
    }

    @Test fun `a sentence that only mentions a speech word without a tag does not tag the quote`() {
        assertEquals(listOf<String?>(null), speakers("\"Never.\" Jane looked at Elizabeth and said nothing more."))
    }

    @Test fun `a tag that belongs to the next quote does not tag this one`() {
        assertEquals(listOf("Jane", "Mr. Darcy"), speakers("\"Never,\" said Jane. \"Always,\" said Mr. Darcy."))
    }

    @Test fun `a semicolon ends the tag of the quote before`() {
        assertEquals(listOf("Jane", "Mr. Darcy"), speakers("\"Never,\" said Jane; \"Always,\" said Mr. Darcy."))
    }

    @Test fun `an interrupted quote has one speaker`() {
        assertEquals(listOf("Elizabeth", "Elizabeth"), speakers("\"I am sure,\" said Elizabeth, \"that you are wrong.\""))
    }
}
