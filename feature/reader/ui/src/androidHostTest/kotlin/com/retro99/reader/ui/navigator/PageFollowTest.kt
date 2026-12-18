package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.LocatorState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/** A page turned by a narration skip keeps the skip's place; a hand turn moves narration. */
class PageFollowTest {

    private val time = TestTimeSource()
    private val follow = PageFollow(time)
    private val calls = mutableListOf<String>()
    private var href = "ch1.xhtml"

    init {
        page("ch1.xhtml", "s1")
        calls.clear()
    }

    private fun page(newHref: String, sentence: String?, narrationOnPage: Boolean = false) {
        val previous = href
        href = newHref
        follow.route(
            previousHref = previous,
            locator = LocatorState(href = newHref, type = "", title = null, progression = null, position = null, totalProgression = null, fragments = null),
            visibleSentenceId = sentence,
            narrationOnPage = narrationOnPage,
            follow = { calls += "follow $it" },
            changeChapter = { sentence, keep -> calls += "chapter $newHref follow=$sentence keep=$keep" },
        )
    }

    @Test
    fun `a relayout that still shows narration's sentence seeks nothing`() {
        page("ch1.xhtml", "s4", narrationOnPage = true)
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `a hand turn after a relayout still moves narration`() {
        page("ch1.xhtml", "s4", narrationOnPage = true)
        page("ch1.xhtml", "s9")
        assertEquals(listOf("follow s9"), calls)
    }

    @Test
    fun `a hand turn soon after a skip that stayed on the page moves narration`() {
        follow.ownMove()
        follow.shownWithoutTurn()
        time += 1.seconds
        page("ch1.xhtml", "s9")
        assertEquals(listOf("follow s9"), calls)
    }

    @Test
    fun `a skip that stays on the page leaves a quicker second skip its own page`() {
        follow.ownMove()
        follow.ownMove()
        follow.shownWithoutTurn()
        page("ch1.xhtml", "s9")
        page("ch1.xhtml", "s12")
        assertEquals(listOf("follow s12"), calls)
    }

    @Test
    fun `the pages of a rebuilt reader seek nothing`() {
        follow.settle()
        page("ch1.xhtml", "s4")
        page("ch1.xhtml", "s3")
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `a hand turn after a rebuilt reader settled moves narration`() {
        follow.settle()
        page("ch1.xhtml", "s4")
        time += 4.seconds
        page("ch1.xhtml", "s9")
        assertEquals(listOf("follow s9"), calls)
    }

    @Test
    fun `a hand turn moves narration to the page`() {
        page("ch1.xhtml", "s9")
        assertEquals(listOf("follow s9"), calls)
    }

    @Test
    fun `a page that follows a skip late seeks nothing`() {
        follow.ownMove()
        time += 2.seconds
        page("ch1.xhtml", "s9")
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `a skip into the next document keeps its place`() {
        follow.ownMove()
        page("ch2.xhtml", "s3")
        assertEquals(listOf("chapter ch2.xhtml follow=null keep=true"), calls)
    }

    @Test
    fun `a hand turn into the next document follows its sentence`() {
        page("ch2.xhtml", "s3")
        assertEquals(listOf("chapter ch2.xhtml follow=s3 keep=false"), calls)
    }

    @Test
    fun `only the first new page after a skip is narration's own`() {
        follow.ownMove()
        page("ch1.xhtml", "s9")
        page("ch1.xhtml", "s20")
        assertEquals(listOf("follow s20"), calls)
    }

    @Test
    fun `two quick skips that each turn a page own both pages`() {
        follow.ownMove()
        follow.ownMove()
        time += 1.seconds
        page("ch1.xhtml", "s9")
        page("ch1.xhtml", "s20")
        page("ch1.xhtml", "s30")
        assertEquals(listOf("follow s30"), calls)
    }

    @Test
    fun `the same page reported again moves nothing`() {
        page("ch1.xhtml", "s1")
        time += 10.seconds
        page("ch1.xhtml", "s1")
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `the first page of another document is a new page though its ids restart`() {
        page("ch2.xhtml", "s1")
        assertEquals(listOf("chapter ch2.xhtml follow=s1 keep=false"), calls)
    }

    @Test
    fun `a hand turn to a title page uses up the skip's mark`() {
        follow.ownMove()
        page("ch2.xhtml", null)
        page("ch2.xhtml", "s1")
        assertEquals(listOf("chapter ch2.xhtml follow=null keep=true", "follow s1"), calls)
    }

    @Test
    fun `a hand turn after the window moves narration`() {
        follow.ownMove()
        time += 3.seconds
        page("ch1.xhtml", "s9")
        assertEquals(listOf("follow s9"), calls)
    }
}
