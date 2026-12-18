package com.retro99.reader.domain.cast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CastVoicePlanTest {
    private val pool = CastVoicePool(listOf("f1", "f2", "f3"), listOf("m1", "m2"), generic = "gen")
    private val people = listOf(
        CastCharacter(1, "Elizabeth", setOf("Elizabeth"), CastGender.Female),
        CastCharacter(2, "Mr. Darcy", setOf("Mr. Darcy"), CastGender.Male),
        CastCharacter(3, "Jane", setOf("Jane"), CastGender.Female),
        CastCharacter(4, "Caroline", setOf("Caroline"), CastGender.Unknown),
    )

    @Test fun `voices follow gender are distinct and deterministic`() {
        val counts = mapOf(1L to 9, 2L to 7, 3L to 4, 4L to 3)
        val a = CastVoiceAssigner.assign(people, counts, pool, "book-1")
        val b = CastVoiceAssigner.assign(people, counts, pool, "book-1")
        assertEquals(a, b)
        val byId = a.associate { it.characterId to it.voiceId }
        assertTrue(byId.getValue(1) in pool.female && byId.getValue(3) in pool.female && byId.getValue(2) in pool.male)
        assertNotEquals(byId[1], byId[3])
        assertEquals(null, byId[4])
    }

    @Test fun `a locked choice is kept and its voice is not given twice`() {
        val locked = listOf(CastVoiceChoice(3, "f1", locked = true))
        val a = CastVoiceAssigner.assign(people, mapOf(1L to 9, 2L to 7, 3L to 4), pool, "x", locked)
        assertEquals("f1", a.first { it.characterId == 3L }.voiceId)
        assertTrue(a.filter { it.characterId != 3L }.none { it.voiceId == "f1" })
    }

    @Test fun `no more voices than the limit are handed out`() {
        val many = (1L..20L).map { CastCharacter(it, "N$it", setOf("N$it"), CastGender.Female) }
        val a = CastVoiceAssigner.assign(many, many.associate { it.id to 5 }, CastVoicePool(List(20) { "f$it" }, emptyList(), "g"), "s", maxVoices = 6)
        assertEquals(6, a.size)
    }

    @Test fun `narration reads in the narrator voice unsure quotes in the generic one and known quotes in their own`() {
        val s = "\"Hello,\" said Elizabeth, \"how are you?\" and left."
        val quotes = CastQuoteFinder.find(s)
        val plan = CastVoicePlan(
            "narr", pool, listOf(CastVoiceChoice(1, "f2", false)),
            listOf(Attribution(1, 0.9, AttributionSource.Rules), null),
        )
        val parts = plan.planSentence(0, s.length, quotes)
        assertEquals(listOf("f2", "narr", "gen", "narr"), parts.map { it.second })
    }

    @Test fun `a quote of a character without a voice reads in the generic voice and adjacent pieces of one voice merge`() {
        val s = "\"One,\" \"two.\""
        val quotes = CastQuoteFinder.find(s)
        val plan = CastVoicePlan("narr", pool, emptyList(), listOf(Attribution(9, 0.9, AttributionSource.Rules), null))
        val parts = plan.planSentence(0, s.length, quotes)
        assertEquals(listOf("gen", "narr", "gen"), parts.map { it.second })
        val none = CastVoicePlan("narr", pool, emptyList(), emptyList()).planSentence(0, 0, quotes)
        assertEquals(0, none.size)
    }
}
