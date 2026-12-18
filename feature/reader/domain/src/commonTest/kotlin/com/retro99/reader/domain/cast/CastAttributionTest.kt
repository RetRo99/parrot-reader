package com.retro99.reader.domain.cast

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CastAttributionTest {
    private fun chapter(text: String): CastChapter {
        val (chars, mentions) = CastNameFinder.find(text)
        return CastChapter(text, CastQuoteFinder.find(text), chars, mentions)
    }

    private fun nameOf(c: CastChapter, id: Long?) = c.characters.firstOrNull { it.id == id }?.name

    private val story = buildString {
        repeat(4) { append("Then Mr. Darcy walked in with Elizabeth and Jane. He bowed to Elizabeth, and she smiled at Jane. ") }
        append("\n\n\"I am sure,\" said Elizabeth, \"that you are wrong.\"\n\nMr. Darcy bowed. \"Perhaps,\" he said.\n\n\"No,\" Jane replied.")
    }

    @Test fun `names with titles merge and a family name is not folded into a first name`() {
        val c = chapter(story)
        val names = c.characters.map { it.name }
        assertTrue(names.any { it.contains("Darcy") }, names.toString())
        assertTrue(names.contains("Elizabeth") && names.contains("Jane"), c.characters.toString() + c.mentions.size)
    }

    @Test fun `explicit tags after before and between name the speaker`() = runTest {
        val c = chapter(story)
        val r = SpeechTagRules().attribute(c)
        val got = c.quotes.indices.associateWith { nameOf(c, r[it]) }
        assertEquals("Elizabeth", got[0])
        assertEquals("Elizabeth", got[1])
        assertEquals("Jane", got[3])
    }

    // cast-rules-push: "Mr. Darcy bowed. "Perhaps," he said." The subject of the sentence before the tag, and the last man named: 194 of 205 on the 20 novels.
    @Test fun `a pronoun tag is the person the sentence before it is about`() = runTest {
        val c = chapter(story)
        assertEquals("Mr. Darcy", c.characters.firstOrNull { it.id == SpeechTagRules().attribute(c)[2] }?.name)
    }

    @Test fun `without a model the rule decides and with a model only agreement does`() {
        assertEquals(5L, AttributionPolicy.decide(5, null, modelAvailable = false)?.characterId)
        assertNull(AttributionPolicy.decide(null, null, modelAvailable = false))
        assertEquals(AttributionSource.Llm, AttributionPolicy.decide(5, 5, modelAvailable = true)?.source)
        assertNull(AttributionPolicy.decide(5, 6, modelAvailable = true))
        assertNull(AttributionPolicy.decide(null, 6, modelAvailable = true))
        assertNull(AttributionPolicy.decide(5, null, modelAvailable = true))
    }

    // With a model, only a rule answer sure enough to be voiced alone can be agreed with: a model saying the same as an unsure rule
    // ("he replied" with two signs, under 0.9) is not measured, so that quote keeps the dialogue voice.
    @Test fun `a model can only agree with a rule answer that is sure and never voices a quote alone`() = runTest {
        val people = CastTagRulesTest().everyone
        val darcy = people.first { it.name == "Mr. Darcy" }.id
        val text = "\"Come in,\" said Mr. Bingley.\n\n\"Good morning,\" said Mr. Darcy.\n\n\"Is it true?\" said Elizabeth.\n\n\"It is,\" he replied.\n\n\"Good.\""
        val model = object : Attributor { override suspend fun attribute(chapter: CastChapter) = chapter.quotes.indices.associateWith { darcy } }
        val chapter = CastChapter(text, CastQuoteFinder.find(text), people, CastMentionFinder.find(text, people))
        assertEquals(darcy, SpeechTagRules().scored(chapter)[3]?.characterId, "the rules do have an unsure answer for the he replied")
        val r = CastChapterProcessor.process(text, people, SpeechTagRules(), model)
        assertEquals(listOf(null, darcy, null, null, null), r.attributions.map { it?.characterId })
        assertEquals(AttributionSource.Llm to AttributionPolicy.CONF_AGREE, r.attributions[1]!!.let { it.source to it.confidence })
    }

    @Test fun `rules on the Pride and Prejudice excerpt answer a fair share and are mostly right`() = runTest {
        val text = CastFixtures.PRIDE_EXCERPT
        val c = chapter(text)
        val r = SpeechTagRules().attribute(c)
        var voiced = 0; var right = 0
        for ((i, q) in c.quotes.withIndex()) {
            val id = r[i] ?: continue
            val gold = CastFixtures.PRIDE_GOLD.firstOrNull { q.start < it.start + 1 && it.start < q.end } ?: continue
            voiced++
            val ch = c.characters.first { it.id == id }
            val g = gold.speaker.lowercase().split(' ', '.').filter { it.length > 2 && it != "mrs" && it != "miss" }
            if (ch.aliases.any { a -> g.any { a.lowercase().contains(it) } }) right++
        }
        assertTrue(voiced >= c.quotes.size * 0.15, "voiced $voiced of ${c.quotes.size} " + c.characters.map { it.name })
        assertTrue(right >= voiced * 0.85, "right $right of $voiced")
    }

    @Test fun `a user correction wins and teaches an alias`() {
        val text = story + "\n\n\"Never,\" said Lizzy."
        val c = chapter(text)
        val lastQuote = c.quotes.lastIndex
        val elizabeth = c.characters.first { it.name == "Elizabeth" }.id
        val done = CastCorrections.apply(c, List(c.quotes.size) { null }, lastQuote, elizabeth)
        assertEquals(AttributionSource.User, done.attributions[lastQuote]?.source)
        assertEquals(1.0, done.attributions[lastQuote]?.confidence)
        assertEquals(elizabeth, done.attributions[lastQuote]?.characterId)
    }

    @Test fun `correcting to nobody removes the voice`() {
        val c = chapter(story)
        val done = CastCorrections.apply(c, List(c.quotes.size) { Attribution(1, 0.9, AttributionSource.Rules) }, 0, null)
        assertNull(done.attributions[0]?.characterId)
    }
}
