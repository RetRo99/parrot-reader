package com.retro99.reader.domain.cast

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** BUG-3: after one character's line the next quotes of other people must not read in that character's voice. */
class CastSpeakerTest {
    private class Run(val chapter: CastChapter, val attributions: List<Attribution?>) {
        fun gold(i: Int) = CastFixtures.PRIDE_GOLD.firstOrNull { chapter.quotes[i].start < it.start + 1 && it.start < chapter.quotes[i].end }
        fun name(id: Long?) = chapter.characters.firstOrNull { it.id == id }
        fun isRight(i: Int): Boolean {
            val g = gold(i)?.speaker?.lowercase()?.split(' ', '.')?.filter { it.length > 2 && it != "mrs" && it != "miss" } ?: return false
            return name(attributions[i]?.characterId)?.aliases?.any { a -> g.any { a.lowercase().contains(it) } } == true
        }
    }

    private suspend fun run(): Run {
        val text = CastFixtures.PRIDE_EXCERPT
        val (people, _) = CastNameFinder.find(text)
        val r = CastChapterProcessor.process(text, people, SpeechTagRules())
        return Run(CastChapter(text, r.quotes, people, CastMentionFinder.find(text, people)), r.attributions)
    }

    @Test fun `end to end on the Pride and Prejudice excerpt few quotes get the wrong person and Darcy is heard`() = runTest {
        val run = run()
        val judged = run.chapter.quotes.indices.filter { run.gold(it) != null }
        val given = judged.filter { run.attributions[it]?.characterId != null }
        val wrong = given.count { !run.isRight(it) }
        val message = "voiced ${given.size} of ${judged.size}, wrong $wrong"
        println("CAST-MEASURE $message right ${given.size - wrong}")
        assertTrue(wrong <= judged.size * 0.10, message)
        assertTrue(given.size >= judged.size * 0.15, message)
        val darcy = run.chapter.characters.first { it.name.contains("Darcy") }.id
        assertTrue(given.any { run.attributions[it]?.characterId == darcy }, "Darcy has no quote: $message")
    }

    @Test fun `a new paragraph that opens a quote is not given the speaker before it`() = runTest {
        val people = listOf(
            CastCharacter(1, "Elizabeth", setOf("Elizabeth"), CastGender.Female),
            CastCharacter(2, "Mr. Darcy", setOf("Mr. Darcy", "Darcy"), CastGender.Male),
        )
        // A stray opening mark leaves the first paragraph's last quote unclosed; Darcy's reply opens the next paragraph.
        val text = CastText.paragraphs("Elizabeth smiled.\n“I think so,” said Elizabeth, “and I add that\n“Never,” cried Mr. Darcy.\n“Then I shall go,” she said.")
        val r = CastChapterProcessor.process(text, people, SpeechTagRules())
        val darcyQuote = r.quotes.indexOfFirst { text.substring(it.start, it.end).startsWith("“Never") }
        assertEquals(2L, r.attributions[darcyQuote]?.characterId)
        val last = r.quotes.lastIndex
        assertNull(r.attributions[last]?.characterId?.takeIf { it == 2L }, "a pronoun reply must not take Darcy's voice")
    }

    @Test fun `the dialogue voice for unknown speakers is never a character's voice`() {
        // System voices carry no gender, so both lists hold every voice, the generic one included.
        val pool = CastVoicePool(listOf("a", "b", "c", "d"), listOf("a", "b", "c", "d"), generic = "d")
        val people = (1L..4L).map { CastCharacter(it, "P$it", setOf("P$it"), if (it % 2 == 0L) CastGender.Male else CastGender.Female) }
        val voices = CastVoiceAssigner.assign(people, people.associate { it.id to 10 }, pool, "book")
        assertTrue(voices.none { it.voiceId == "d" }, voices.toString())
        assertEquals(3, voices.size)
        assertNotEquals(voices.map { it.voiceId }.toSet().size, 0)
    }

    @Test fun `a person the user locked to the dialogue voice keeps it`() {
        val pool = CastVoicePool(listOf("a", "b"), listOf("a", "b"), generic = "b")
        val people = listOf(CastCharacter(1, "P1", setOf("P1"), CastGender.Female))
        val voices = CastVoiceAssigner.assign(people, mapOf(1L to 3), pool, "book", locked = listOf(CastVoiceChoice(1, "b", true)))
        assertEquals("b", voices.single().voiceId)
    }
}
