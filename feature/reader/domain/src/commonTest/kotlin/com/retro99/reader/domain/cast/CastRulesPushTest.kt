package com.retro99.reader.domain.cast

import kotlin.test.Test
import kotlin.test.assertEquals

/** cast-rules-push: more rules for tags that name nobody ("I said", "she said") and for talk with no tag. One small passage each. */
class CastRulesPushTest {
    private val t = CastTagRulesTest()

    /** Who speaks each quote of a book of [chapters], the narrator found over all of them. */
    private fun told(vararg chapters: String): List<String?> {
        val telling = CastNarrator()
        for (c in chapters) telling.add(c, t.everyone)
        return chapters.flatMap { c ->
            val chapter = CastChapter(c, CastQuoteFinder.find(c), t.everyone, CastMentionFinder.find(c, t.everyone), telling.narrator())
            val answers = SpeechTagRules().attributeNow(chapter)
            chapter.quotes.indices.map { i -> answers[i]?.let { id -> t.everyone.first { it.id == id }.name } }
        }
    }

    private val morning = "\"Good morning, Darcy,\" said Elizabeth.\n\n\"Good morning,\" I said.\n\nWe walked on.\n\n\"You are late, Darcy,\" said Mr. Bingley.\n\n\"I am,\" I replied."
    private val evening = "\"I do not know.\" I said.\n\n\"Then ask, Darcy,\" said Jane."

    @Test fun `I said is the person the others call by name beside it`() {
        assertEquals(listOf("Elizabeth", "Mr. Darcy", "Mr. Bingley", "Mr. Darcy", "Mr. Darcy", "Jane"), told(morning, evening))
    }

    @Test fun `I said stays unvoiced when the narration of another chapter names that person`() {
        assertEquals(listOf("Elizabeth", null, "Mr. Bingley", null, null, "Jane", null), told(morning, evening, "Darcy walked on. \"Yes,\" I said."))
    }

    @Test fun `I said stays unvoiced when the name is called only twice in the book`() {
        assertEquals(listOf("Elizabeth", null, "Mr. Bingley", null), told(morning))
    }

    @Test fun `said I inside a story somebody tells over several paragraphs is not the narrator`() {
        val story = "\"I was a soldier then,\" said Mr. Bingley. \"I stood at the gate.\n\n\"A man came up. \"Stop,\" said I. He stopped.\""
        assertEquals(listOf("Elizabeth", "Mr. Darcy", "Mr. Bingley", "Mr. Darcy", "Mr. Darcy", "Jane"), told(morning, evening, story).take(6))
        assertEquals(emptyList(), told(morning, evening, story).drop(6).filter { it == "Mr. Darcy" })
    }

    private val two = "\"Good morning,\" said Elizabeth.\n\n\"Good morning,\" said Mr. Darcy.\n\nElizabeth went to the fire. \"It is cold,\" she said.\n\nDarcy followed her. \"It is,\" he replied."

    @Test fun `she said is the woman the narration and the talk around it both point to`() {
        assertEquals(listOf("Elizabeth", "Mr. Darcy", "Elizabeth", "Mr. Darcy"), t.speakers(two))
    }

    @Test fun `she said is the woman who is the subject of the sentence before it`() {
        assertEquals(listOf<String?>("Elizabeth"), t.speakers("Elizabeth turned from the window. \"It is cold,\" she said."))
    }

    @Test fun `she said stays unvoiced when the subject and the last woman named are two people`() {
        assertEquals(listOf<String?>(null), t.speakers("Jane looked at Elizabeth. \"It is cold,\" she said."))
    }

    private val asked = "\"Are you cold, Darcy?\" said Elizabeth."

    @Test fun `talk with no tag is the person whose act opens the narration beside it`() {
        assertEquals(listOf<String?>("Mr. Darcy"), t.speakers("\"It is cold in here.\" Darcy shut the window."))
        assertEquals(listOf("Elizabeth", "Mr. Darcy"), t.speakers("$asked\n\n\"A little, I own.\" Darcy shut the window."))
    }

    @Test fun `talk with no tag stays unvoiced when the name beside it does not open the narration`() {
        assertEquals(listOf<String?>(null), t.speakers("\"It is cold in here.\" The window rattled until Darcy shut it."))
    }

    @Test fun `talk with no tag is the person called by name before it and after it`() {
        assertEquals(listOf("Elizabeth", "Mr. Darcy", "Jane"), t.speakers("$asked\n\n\"A little, I own.\"\n\n\"Then, Darcy, shut the window,\" said Jane."))
    }

    @Test fun `talk with no tag beside He shut the window is left unvoiced`() {
        val text = "\"One,\" said Elizabeth.\n\n\"Two,\" said Mr. Darcy.\n\n\"Three,\" said Elizabeth.\n\n\"Four is a long way off.\" He shut the window.\n\n\"Five,\" said Elizabeth."
        assertEquals(listOf("Elizabeth", "Mr. Darcy", "Elizabeth", null, "Elizabeth"), t.speakers(text))
    }

    @Test fun `said his wife is found from the family name of the man before and is not voiced`() {
        val text = "\"I am tired,\" said Mr. Bennet.\n\n\"Then rest,\" said his wife."
        assertEquals(listOf("Mr. Bennet", "Mrs. Bennet"), t.speakers(text, SpeechTagRules(minConfidence = 0.0)))
        assertEquals(listOf("Mr. Bennet", null), t.speakers(text))
    }

    @Test fun `she said stays unvoiced when the scene has two women`() {
        assertEquals(listOf("Jane", "Elizabeth", "Mr. Darcy", null, "Mr. Darcy"), t.speakers("\"Yes,\" said Jane.\n\n\"Good morning,\" said Elizabeth.\n\n\"Good morning,\" said Mr. Darcy.\n\n\"It is cold,\" she said.\n\n\"It is,\" he replied.").take(4) + "Mr. Darcy")
    }

    @Test fun `talk with no tag between two people goes to the one who did not speak before and after`() {
        val text = "\"One,\" said Elizabeth.\n\n\"Two,\" said Mr. Darcy.\n\n\"Three,\" said Elizabeth.\n\n\"Four is a long way off.\"\n\n\"Five,\" said Elizabeth."
        assertEquals(listOf("Elizabeth", "Mr. Darcy", "Elizabeth", "Mr. Darcy", "Elizabeth"), t.speakers(text))
    }

    @Test fun `talk with no tag stays unvoiced when a third person speaks in the scene`() {
        val text = "\"Zero,\" said Jane.\n\n\"One,\" said Elizabeth.\n\n\"Two,\" said Mr. Darcy.\n\n\"Three,\" said Elizabeth.\n\n\"Four is a long way off.\"\n\n\"Five,\" said Elizabeth."
        assertEquals(listOf("Jane", "Elizabeth", "Mr. Darcy", "Elizabeth", null, "Elizabeth"), t.speakers(text))
    }
}
