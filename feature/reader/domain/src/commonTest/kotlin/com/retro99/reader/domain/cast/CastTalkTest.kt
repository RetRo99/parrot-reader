package com.retro99.reader.domain.cast

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The conversation model with its trained weights: what it reads from a back-and-forth, and that it never overrules the rules. */
class CastTalkTest {
    private val tags = CastTagRulesTest()

    // A guard on the overseer's decision of 2026-11-14: turning the model on again is a change of this test too, with the numbers that allow it.
    @Test fun `the conversation model is off in the app until its own quotes hold 95 percent on unseen novels`() {
        assertFalse(CastTalk.ENABLED, "scripts/cast-talk/fit.py must pick a threshold first")
    }

    /** Who the model's best sequence gives each paragraph of talk to: a name, "-" for nobody. */
    private fun sequence(text: String): List<String> {
        val chapter = CastChapter(text, CastQuoteFinder.find(text), tags.everyone, CastMentionFinder.find(text, tags.everyone))
        val engine = CastTagEngine(chapter)
        val talk = CastTalk.of(chapter, engine, engine.run())
        return talk.runs.flatMap { run ->
            val d = talk.decode(run, CastTalkModel.weights)
            (run.lo until run.hi).map { t -> tags.everyone.firstOrNull { it.id == talk.cands[t][d.label[t - run.lo]] }?.name ?: "-" }
        }
    }

    @Test fun `untagged replies after two tagged ones go back and forth`() {
        val text = "\"Good morning,\" said Mr. Darcy.\n\n\"Is it true?\" said Elizabeth.\n\n\"It is.\"\n\n\"And will you go?\"\n\n\"I will.\""
        assertEquals(listOf("Mr. Darcy", "Elizabeth", "Mr. Darcy", "Elizabeth", "Mr. Darcy"), sequence(text))
    }

    @Test fun `the person called by name answers`() {
        assertEquals(listOf("Elizabeth", "Mr. Bingley"), sequence("\"Is it late, Mr. Bingley?\" said Elizabeth.\n\n\"Not very.\""))
    }

    @Test fun `a he replied is the man of the talk and a she replied is never a man`() {
        val talk = "\"Good morning,\" said Mr. Darcy.\n\n\"Is it true?\" said Elizabeth.\n\n\"It is,\" "
        assertEquals("Mr. Darcy", sequence(talk + "he replied.")[2])
        assertNotEquals("Mr. Darcy", sequence(talk + "she replied.")[2])
    }

    @Test fun `a described speaker stays in the dialogue voice`() {
        val text = "\"Good morning,\" said Mr. Darcy.\n\n\"Is it true?\" said the old lady.\n\n\"It is,\" said Mr. Darcy."
        assertEquals(listOf("Mr. Darcy", null, "Mr. Darcy"), tags.speakers(text, SpeechTagRules(talk = true)))
    }

    @Test fun `the model never changes a quote the rules voiced`() {
        val text = "\"Good morning,\" said Mr. Darcy.\n\n\"Is it true, Mr. Darcy?\" said Elizabeth.\n\n\"It is,\" he replied.\n\n\"When?\"\n\n" +
            "\"Tomorrow,\" said Jane. \"Or the day after.\"\n\n\"So soon!\"\n\n\"Yes, Elizabeth.\"\n\n\"Then I shall come,\" said Mr. Bingley."
        val chapter = CastChapter(text, CastQuoteFinder.find(text), tags.everyone, CastMentionFinder.find(text, tags.everyone))
        val rules = SpeechTagRules().answers(chapter)
        val both = SpeechTagRules(talk = true).answers(chapter)
        assertTrue(rules.size >= 5, "rules: $rules")
        for ((i, a) in rules) assertEquals(a, both[i], "quote $i")
    }

    @Test fun `answers the rules leave open are voiced only when likely enough`() {
        val text = "\"Good morning,\" said Mr. Darcy.\n\n\"Is it true?\" said Elizabeth.\n\n\"It is,\" said Mr. Darcy.\n\n\"And will you go?\" said Elizabeth.\n\n" +
            "\"I will.\"\n\n\"When?\"\n\n\"Tomorrow.\"\n\n\"So soon!\""
        val chapter = CastChapter(text, CastQuoteFinder.find(text), tags.everyone, CastMentionFinder.find(text, tags.everyone))
        val engine = CastTagEngine(chapter)
        val talk = CastTalk.of(chapter, engine, engine.run())
        fun names(threshold: Double) = talk.answers(threshold).entries.sortedBy { it.key }.map { (i, a) -> i to tags.everyone.first { it.id == a.characterId }.name }
        assertEquals(listOf(6 to "Mr. Darcy", 7 to "Elizabeth"), names(0.0).takeLast(2))
        assertTrue(talk.answers(0.0).values.all { it.rule == "talk" && it.confidence in 0.0..1.0 })
        assertEquals(emptyList(), names(1.01))
        assertEquals(names(CastTalkWeights.THRESHOLD), tags.speakers(text, SpeechTagRules(talk = true)).mapIndexedNotNull { i, n -> n?.takeIf { i >= 4 }?.let { i to it } }.filter { (i, _) -> i in talk.answers().keys })
    }

    @Test fun `the trees give the probability the fit computed`() {
        assertTrue(CastTalkWeights.CHECK_ROW.isNotEmpty(), "no trained model")
        assertTrue(abs(CastTalkModel.probability(CastTalkWeights.CHECK_ROW) - CastTalkWeights.CHECK_P) < 1e-6)
    }
}
