package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.ReadAloudChunk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A page turned by hand while reading stays where it was put (RA-13, audit B5). */
class ReadAloudPageFollowerTest {

    private val onPage = mutableSetOf<String>()
    private val moves = mutableListOf<String>()
    private val turns = mutableListOf<Boolean>()
    private val durations = mutableListOf<Long>()

    /** Every highlight drawn: by draw, or by highlight when it was not drawn before. */
    private val drawn = mutableListOf<String>()

    private val follower = ReadAloudPageFollower(
        isOnPage = { id -> id in onPage },
        draw = { locator -> drawn += locator.fragments!!.single() },
        clear = { clears++ },
        highlight = { locator, durationMs, goToSentence, turnWithVoice, alreadyDrawn ->
            durations += durationMs
            if (goToSentence) moves += locator.fragments!!.single()
            turns += turnWithVoice
            if (!alreadyDrawn) drawn += locator.fragments!!.single()
        },
    )

    private var clears = 0

    @Test
    fun `a reader who moved before the first sentence can return to the current voice`() = runTest {
        follower.onPageShown(pageHref = "other", narratedHref = null)
        follower.onSentence(sentence("voice", "s1"), pageHref = "other", durationMs = 1_000, keepReaderPage = true)
        follower.onSentence(sentence("voice", "s2"), pageHref = "other", durationMs = 1_000)

        assertFalse(follower.isFollowing.value)
        assertEquals(emptyList(), moves)
        follower.backToVoice()
        assertTrue(follower.isFollowing.value)
        assertEquals(listOf("s2"), moves)
    }

    @Test
    fun `a voice that starts on the chosen page already follows`() = runTest {
        onPage += "s1"
        follower.onSentence(sentence("voice", "s1"), pageHref = "voice", durationMs = 1_000, keepReaderPage = true)

        assertTrue(follower.isFollowing.value)
        assertEquals(emptyList(), moves)
    }

    @Test
    fun `a sentence lit early is the one drawn again after the page is rebuilt`() = runTest {
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        follower.showEarly(sentence("one", "s2"))
        drawn.clear()

        follower.redraw(reading = { false })

        assertEquals(listOf("s2"), drawn, "a rotation while a tapped sentence loads drew the sentence before it")
    }

    @Test
    fun `an early light taken off leaves nothing to draw again`() = runTest {
        onPage += "s1"
        follower.showEarly(sentence("one", "s2"))
        follower.showEarly(null)
        drawn.clear()

        follower.redraw(reading = { false })

        assertEquals(emptyList(), drawn)
    }

    @Test
    fun `back to the voice after an early light came off goes to the sentence the voice holds`() = runTest {
        // QA-BUG-0947: the voice reads s4, a double tap lights s9, the reader turns to another chapter (the light comes off,
        // TappedSentenceHighlight.pageMoved), and "Back to the voice" has to find s4 again, not an empty follower.
        follower.onSentence(sentence("one", "s4"), pageHref = "one", durationMs = 1_000)
        follower.showEarly(sentence("one", "s9"))
        follower.showEarly(null)
        follower.onPageShown(pageHref = "two", narratedHref = "one")
        moves.clear()

        follower.backToVoice()

        assertEquals(listOf("s4"), moves, "Back to the voice had nothing to go to after an early light came off")
    }

    @Test
    fun `an early light for the sentence the voice already shows changes nothing`() = runTest {
        // A late tap: the voice reached s9 first, and its duration is what the page turn is timed from.
        onPage += "s9"
        follower.onSentence(sentence("one", "s9"), pageHref = "one", durationMs = 4_000)
        drawn.clear()
        durations.clear()

        follower.showEarly(sentence("one", "s9"))
        follower.redraw(reading = { true })

        assertEquals(listOf(4_000L), durations, "the redraw timed the page turn from the early light, not the voice's duration")
        assertEquals(listOf("s9"), drawn, "the early light drew the sentence a second time")
        follower.showEarly(null)
        follower.backToVoice()
        assertEquals(4_000L, durations.last(), "taking the light off lost the voice's duration")
    }

    @Test
    fun `a tap on a sentence while its second part plays lights the part the voice restarts at`() = runTest {
        // QA-BUG-1134: the guard compared href and element only, so the tap drew nothing and the light stayed on part 2.
        val first = ReadAloudChunk("first", start = 0.0, end = 0.5)
        val second = ReadAloudChunk("second", start = 0.5, end = 1.0)
        val drawnChunks = mutableListOf<ReadAloudChunk?>()
        val chunked = ReadAloudPageFollower(
            isOnPage = { true },
            highlight = { locator, _, _, _, _ -> drawnChunks += locator.readAloudChunk },
        )
        chunked.onSentence(sentence("one", "s9").copy(readAloudChunk = second), pageHref = "one", durationMs = 4_000)
        drawnChunks.clear()

        chunked.showEarly(sentence("one", "s9").copy(readAloudChunk = first))

        assertEquals(listOf<ReadAloudChunk?>(first), drawnChunks, "the tap on part 1 drew nothing while part 2 was lit")
    }

    @Test
    fun `an early light given back is shown with the duration the voice held`() = runTest {
        // QA-BUG-1135: the cancel or failure give-back went through showEarly and left the sentence at 0 ms.
        onPage += "s4"
        follower.onSentence(sentence("one", "s4"), pageHref = "one", durationMs = 4_000)
        follower.showEarly(sentence("one", "s9"))
        durations.clear()

        follower.showEarly(sentence("one", "s4"), restoreHeld = true)
        follower.redraw(reading = { true })

        assertTrue(durations.isNotEmpty() && durations.all { it == 4_000L }, "the given-back light was timed from 0 ms: $durations")
    }

    /** A follower that records what it draws as (element, part, duration). */
    private fun chunkedFollower(lit: MutableList<Triple<String, ReadAloudChunk?, Long>>) = ReadAloudPageFollower(
        isOnPage = { true },
        highlight = { locator, durationMs, _, _, _ -> lit += Triple(locator.fragments!!.single(), locator.readAloudChunk, durationMs) },
    )

    private val part1 = ReadAloudChunk("first", start = 0.0, end = 0.5)
    private val part2 = ReadAloudChunk("second", start = 0.5, end = 1.0)

    @Test
    fun `a late tap with no part on the sentence being read does not replace its real duration`() = runTest {
        // QA-BUG-1134 edge: tappedLocator has no part while the chapter's sentences are not loaded; `refined` adds it later.
        val lit = mutableListOf<Triple<String, ReadAloudChunk?, Long>>()
        val chunked = chunkedFollower(lit)
        chunked.onSentence(sentence("one", "s9").copy(readAloudChunk = part2), pageHref = "one", durationMs = 4_000)
        lit.clear()

        chunked.showEarly(sentence("one", "s9"))

        assertEquals(emptyList(), lit, "the late tap lit the sentence again at 0 ms")
    }

    @Test
    fun `a new tap on another part of the sentence held before the early light is lit as that part`() = runTest {
        // QA-BUG-1135 edge: the give-back branch ignored the part, kept shown = held and drew the tap's locator.
        val lit = mutableListOf<Triple<String, ReadAloudChunk?, Long>>()
        val chunked = chunkedFollower(lit)
        chunked.onSentence(sentence("one", "s4").copy(readAloudChunk = part2), pageHref = "one", durationMs = 4_000)
        chunked.showEarly(sentence("one", "s9"))
        lit.clear()

        chunked.showEarly(sentence("one", "s4").copy(readAloudChunk = part1))
        assertEquals(listOf(Triple("s4", part1 as ReadAloudChunk?, 0L)), lit, "a tap on part 1 was taken for a give-back of part 2")
        lit.clear()

        chunked.redraw(reading = { false })
        assertEquals(listOf("s4" to part1), lit.map { it.first to it.second }, "shown and lit disagree")
    }

    @Test
    fun `a fresh tap without a resolved part does not restore the previously held part`() = runTest {
        val lit = mutableListOf<Triple<String, ReadAloudChunk?, Long>>()
        val chunked = chunkedFollower(lit)
        chunked.onSentence(sentence("one", "s4").copy(readAloudChunk = part2), pageHref = "one", durationMs = 4_000)
        chunked.showEarly(sentence("one", "s9"))
        lit.clear()

        chunked.showEarly(sentence("one", "s4"))

        assertEquals(listOf<Triple<String, ReadAloudChunk?, Long>>(Triple("s4", null, 0L)), lit)
    }

    @Test
    fun `a given back light is lit as the part the voice held`() = runTest {
        val lit = mutableListOf<Triple<String, ReadAloudChunk?, Long>>()
        val chunked = chunkedFollower(lit)
        chunked.onSentence(sentence("one", "s4").copy(readAloudChunk = part2), pageHref = "one", durationMs = 4_000)
        chunked.showEarly(sentence("one", "s9"))
        lit.clear()

        chunked.showEarly(sentence("one", "s4"), restoreHeld = true)

        assertEquals(listOf(Triple("s4", part2 as ReadAloudChunk?, 4_000L)), lit)
    }

    @Test
    fun `a second early light replaces the first and is the one drawn again`() = runTest {
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        follower.showEarly(sentence("one", "s2"))
        follower.showEarly(sentence("one", "s3"))
        assertEquals(listOf("s1", "s2", "s3"), drawn)
        drawn.clear()

        follower.redraw(reading = { false })

        assertEquals(listOf("s3"), drawn, "the first tapped sentence came back after a second one")
    }

    @Test
    fun `showEarly null clears the page and gives the voice's sentence back to Back to the voice`() = runTest {
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        follower.showEarly(sentence("one", "s2"))
        follower.showEarly(null)
        assertEquals(1, clears, "the light stayed on the page")
        moves.clear()

        follower.backToVoice()

        assertEquals(listOf("s1"), moves)
    }

    @Test
    fun `the voice moving past the early light takes the light with it`() = runTest {
        onPage += "s1"
        onPage += "s2"
        onPage += "s3"
        follower.showEarly(sentence("one", "s2"))
        follower.onSentence(sentence("one", "s2"), pageHref = "one", durationMs = 1_000)
        follower.onSentence(sentence("one", "s3"), pageHref = "one", durationMs = 1_000)
        drawn.clear()

        follower.redraw(reading = { true })

        assertEquals(listOf("s3"), drawn, "a stale light on the sentence the voice left")
    }

    @Test
    fun `a light taken off after the voice moved on does not bring back the sentence before the early light`() = runTest {
        onPage += "s1"
        onPage += "s3"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        follower.showEarly(sentence("one", "s2"))
        follower.onSentence(sentence("one", "s3"), pageHref = "one", durationMs = 1_000)
        follower.showEarly(null)
        drawn.clear()

        follower.redraw(reading = { true })

        assertEquals(listOf("s3"), drawn, "the sentence before the early light was drawn after the voice moved on")
    }

    @Test
    fun `a page shown that holds the early light keeps following and one that does not stops it`() = runTest {
        onPage += "s2"
        follower.showEarly(sentence("one", "s2"))

        follower.onPageShown(pageHref = "one", narratedHref = "one")
        assertTrue(follower.isFollowing.value, "the page with the lit sentence was not followed")

        follower.onPageShown(pageHref = "two", narratedHref = "one")
        assertFalse(follower.isFollowing.value, "a page without the lit sentence was still followed")

        follower.onPageShown(pageHref = "one", narratedHref = "one")
        assertTrue(follower.isFollowing.value, "coming back to the lit sentence did not follow it again")
    }

    @Test
    fun `a sentence off the shown page after an early light stops following even on the same chapter`() = runTest {
        follower.showEarly(sentence("one", "s2")) // s2 is not on the page now

        follower.onPageShown(pageHref = "one", narratedHref = "one")

        assertFalse(follower.isFollowing.value)
    }

    @Test
    fun `a sentence already on the page is never navigated to`() = runTest {
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        assertEquals(emptyList(), moves)
        assertEquals(listOf(true), turns)
    }

    @Test
    fun `RA-2 review - a sentence is highlighted once - before the page check`() = runTest {
        val order = mutableListOf<String>()
        val follower = ReadAloudPageFollower(
            isOnPage = { id -> order += "check:$id"; id in onPage },
            draw = { locator -> order += "draw:${locator.fragments!!.single()}" },
            highlight = { locator, _, goToSentence, _, alreadyDrawn ->
                if (!alreadyDrawn || goToSentence) order += "highlight:${locator.fragments!!.single()}:go=$goToSentence:drawn=$alreadyDrawn"
            },
        )
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        // Off the page: moved to, but not drawn a second time.
        follower.onSentence(sentence("one", "s2"), pageHref = "one", durationMs = 1_000)

        assertEquals(
            listOf("draw:s1", "check:s1", "draw:s2", "check:s2", "highlight:s2:go=true:drawn=true"),
            order,
        )
    }

    @Test
    fun `RA-2 review - a sentence in a chapter not shown is drawn by the move to it`() = runTest {
        follower.onSentence(sentence("two", "s1"), pageHref = "one", durationMs = 1_000)

        assertEquals(listOf("s1"), drawn, "drawn once, with the move")
        assertEquals(listOf("s1"), moves)
    }

    @Test
    fun `a sentence off the page is followed while following`() = runTest {
        follower.onSentence(sentence("one", "s2"), pageHref = "one", durationMs = 1_000)
        assertEquals(listOf("s2"), moves)
    }

    @Test
    fun `a page turned by hand stops following until the voice's page is back`() = runTest {
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)

        // The reader swipes two pages ahead: the voice's sentence is not there.
        onPage.clear()
        follower.onPageShown(pageHref = "one", narratedHref = "one")
        assertFalse(follower.isFollowing.value)
        follower.onSentence(sentence("one", "s2"), pageHref = "one", durationMs = 1_000)
        assertEquals(emptyList(), moves, "the page was pulled back")
        assertEquals(false, turns.last(), "a long sentence may not turn the reader's page")

        // Back on the page that holds the voice's sentence: following again.
        onPage += "s2"
        follower.onPageShown(pageHref = "one", narratedHref = "one")
        assertTrue(follower.isFollowing.value)
        follower.onSentence(sentence("one", "s3"), pageHref = "one", durationMs = 1_000)
        assertEquals(listOf("s3"), moves)
    }

    @Test
    fun `back to the voice goes to the sentence being read`() = runTest {
        follower.onSentence(sentence("one", "s4"), pageHref = "one", durationMs = 1_000)
        moves.clear()
        follower.onPageShown(pageHref = "one", narratedHref = "one")
        assertFalse(follower.isFollowing.value)

        follower.backToVoice()

        assertTrue(follower.isFollowing.value)
        assertEquals(listOf("s4"), moves)
    }

    @Test
    fun `a manual turn into another chapter stops following - not reading`() = runTest {
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        follower.onPageShown(pageHref = "two", narratedHref = "one")
        assertFalse(follower.isFollowing.value)
        // The voice stays in its chapter and the next sentence does not pull the page back.
        follower.onSentence(sentence("one", "s2"), pageHref = "two", durationMs = 1_000)
        assertEquals(emptyList(), moves)
        assertFalse(shouldReloadTtsChapter(previousHref = "one", newHref = "two", narratedHref = "one"))
    }

    @Test
    fun `the end-of-sentence turn never goes past the narrated chapter`() {
        val runsOn = SentenceVisibilityResult(visibleFraction = 0.5, needsPageTurn = true, continuesOnLaterPage = true)
        val lastPage = SentenceVisibilityResult(visibleFraction = 1.0, needsPageTurn = true, continuesOnLaterPage = false)
        assertTrue(pendingPageTurnAllowed(pageHref = "one", narratedHref = "one", visibility = runsOn))
        // Last page of the chapter: the sentence ends here, so a turn would leave the chapter.
        assertFalse(pendingPageTurnAllowed(pageHref = "one", narratedHref = "one", visibility = lastPage))
        // The page is already somewhere else.
        assertFalse(pendingPageTurnAllowed(pageHref = "two", narratedHref = "one", visibility = runsOn))
    }

    @Test
    fun `lines on a later page of the chapter are reported`() {
        val result = SentenceVisibilityChecker.parseVisibilityResult(
            json = """{"status":"found","totalLines":4,"linesOffScreen":2,"linesAfterPage":2,"firstCharOffset":10.0,"vw":400.0}""",
            elementId = "s5",
        )
        assertTrue(result.continuesOnLaterPage)
    }

    // QA-BUG-2733: a page cut again by a new viewport height is not a page turned by hand.
    @Test
    fun `a page cut again after the viewport changed keeps following and goes to the sentence`() = runTest {
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        moves.clear()
        follower.viewportResized()
        onPage.clear() // the new cut put the sentence on another page
        follower.onPageShown(pageHref = "one", narratedHref = "one")

        assertTrue(follower.isFollowing.value)
        assertEquals(listOf("s1"), moves)
    }

    @Test
    fun `a page that does not hold the sentence still stops following when the viewport did not change`() = runTest {
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        onPage.clear()
        follower.onPageShown(pageHref = "one", narratedHref = "one")

        assertFalse(follower.isFollowing.value)
    }

    @Test
    fun `a page turned by hand long after the viewport changed stops following`() = runTest {
        val late = ReadAloudPageFollower(isOnPage = { false }, highlight = { _, _, _, _, _ -> }, reflowWindow = kotlin.time.Duration.ZERO)
        late.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000, keepReaderPage = false)
        late.viewportResized()
        late.onPageShown(pageHref = "one", narratedHref = "one")

        assertFalse(late.isFollowing.value)
    }

    @Test
    fun `the viewport changing does not make a reader who went elsewhere follow again`() = runTest {
        follower.onPageShown(pageHref = "other", narratedHref = null)
        follower.onSentence(sentence("voice", "s1"), pageHref = "other", durationMs = 1_000, keepReaderPage = true)
        moves.clear()
        follower.viewportResized()
        follower.onPageShown(pageHref = "other", narratedHref = "voice")

        assertFalse(follower.isFollowing.value)
        assertEquals(emptyList(), moves)
    }

    @Test
    fun `a viewport change before the first sentence still keeps the first cut from stopping following`() = runTest {
        follower.viewportResized() // Play: the page is cut again, then the voice's first sentence starts
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        moves.clear()
        onPage.clear()
        follower.onPageShown(pageHref = "one", narratedHref = "one")

        assertTrue(follower.isFollowing.value)
        assertEquals(listOf("s1"), moves)
    }

    @Test
    fun `a page the reader turned right after the viewport changed is theirs and stops following`() = runTest {
        onPage += "s1"
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        follower.viewportResized()
        follower.readerTouchedPage()
        onPage.clear()
        follower.onPageShown(pageHref = "one", narratedHref = "one")
        assertFalse(follower.isFollowing.value, "a page that does not hold the sentence after a touch is the reader's")
    }

    private fun sentence(href: String, id: String) = LocatorState(
        href = href, type = "application/xhtml+xml", title = null, progression = null,
        position = null, totalProgression = null, fragments = listOf(id),
    )

    @Test
    fun `RA-23 - a part's page turn comes when the voice reaches the page's end within that part`() {
        val second = ReadAloudChunk("second", start = 0.5, end = 1.0)
        val first = ReadAloudChunk("first", start = 0.0, end = 0.5)

        assertEquals(600L, readAloudPageTurnDelayMs(0.6, null, 1_000L))
        assertEquals(null, readAloudPageTurnDelayMs(0.6, first, 1_000L), "the page's end comes in a later part")
        assertEquals(250L, readAloudPageTurnDelayMs(0.625, second, 1_000L))
        assertEquals(0L, readAloudPageTurnDelayMs(0.3, second, 1_000L), "already past the page's end")
    }
    private val runsOn = SentenceVisibilityResult(visibleFraction = 1.0 / 3, needsPageTurn = true, continuesOnLaterPage = true)

    @Test
    fun `a long sentence's part turns the page when the voice reaches the page's end`() = runTest {
        var turned = 0
        // A third of the sentence is on the page and the first part is two thirds of it: half way through that part.
        val job = launchReadAloudPageTurn(runsOn, ReadAloudChunk("first", 0.0, 2.0 / 3), 1_000L, "one", { "one" }, { runsOn }) { turned++ }
        assertTrue(job != null)
        advanceTimeBy(499); runCurrent()
        assertEquals(0, turned, "not before the voice reaches the page's end")
        advanceTimeBy(2); runCurrent()
        assertEquals(1, turned)
    }

    @Test
    fun `a part read before the page's end schedules no turn`() = runTest {
        val wholeOnPage = runsOn.copy(visibleFraction = 0.4)
        assertNull(launchReadAloudPageTurn(wholeOnPage, ReadAloudChunk("first", 0.0, 0.3), 1_000L, "one", { "one" }, { runsOn }) {})
        assertNull(launchReadAloudPageTurn(runsOn.copy(needsPageTurn = false), null, 1_000L, "one", { "one" }, { runsOn }) {})
    }

    @Test
    fun `a page turned by hand before the delayed turn is not turned again`() = runTest {
        var turned = 0
        // After a hand turn the sentence ends on the page shown: no later page of it to turn to.
        val afterHandTurn = runsOn.copy(continuesOnLaterPage = false)
        launchReadAloudPageTurn(runsOn, null, 1_000L, "one", { "one" }, { afterHandTurn }) { turned++ }
        // Or the reader went to another chapter.
        launchReadAloudPageTurn(runsOn, null, 1_000L, "one", { "two" }, { runsOn }) { turned++ }
        advanceTimeBy(2_000); runCurrent()
        assertEquals(0, turned)
    }

    @Test
    fun `a turn due at once still waits the shortest delay`() = runTest {
        var turned = 0
        launchReadAloudPageTurn(runsOn, ReadAloudChunk("second", 0.5, 1.0), 1_000L, "one", { "one" }, { runsOn }) { turned++ }
        advanceTimeBy(MIN_PAGE_TURN_DELAY_MS - 1); runCurrent()
        assertEquals(0, turned)
        advanceTimeBy(2); runCurrent()
        assertEquals(1, turned)
    }

    @Test
    fun `a stale sentence is never drawn after a newer one`() = runTest {
        // What lands on the page, in the order it lands. The page's script for the redraw is slow (a busy phone).
        val effects = mutableListOf<String>()
        val slowRedraw = CompletableDeferred<Unit>()
        val follower = ReadAloudPageFollower(
            isOnPage = { true },
            draw = { locator -> effects += locator.fragments!!.single() },
            highlight = { locator, _, _, _, alreadyDrawn ->
                if (!alreadyDrawn) {
                    slowRedraw.await()
                    effects += locator.fragments!!.single()
                }
            },
        )
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)

        launch { follower.redraw { true } } // the page's document was built again: s1 is drawn again, slowly
        runCurrent()
        launch { follower.onSentence(sentence("one", "s2"), pageHref = "one", durationMs = 1_000) }
        runCurrent()
        slowRedraw.complete(Unit)
        runCurrent()

        assertEquals("s2", effects.last(), "the sentence now read is what the page shows, in $effects")
    }

    @Test
    fun `a slow page report never undoes the follow that came after it`() = runTest {
        // The page report of a rotation's reflow asks the page, slowly; meanwhile the voice is followed again.
        val slowCheck = CompletableDeferred<Boolean>()
        var slow = false
        val follower = ReadAloudPageFollower(
            isOnPage = { if (slow) slowCheck.await() else true },
            highlight = { _, _, _, _, _ -> },
        )
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)

        slow = true
        launch { follower.onPageShown(pageHref = "one", narratedHref = "one") } // asks: is s1 on this page?
        runCurrent()
        slow = false
        launch { follower.backToVoice() }
        runCurrent()
        slowCheck.complete(false) // the old layout's answer: not on the page
        runCurrent()

        assertTrue(follower.isFollowing.value, "the follow that came last stands")
    }

    /** A follower whose page check of the sentence before can be held, with every call to the page in order. */
    private class HeldPageCheck {
        val gate = CompletableDeferred<Boolean>()
        val calls = mutableListOf<String>()
        val follower = ReadAloudPageFollower(
            isOnPage = { gate.await() },
            draw = { calls += "draw:${it.fragments!!.single()}" },
            clear = { calls += "clear" },
            highlight = { locator, _, _, _, drawn -> calls += "highlight:${locator.fragments!!.single()}:drawn=$drawn" },
        )
    }

    @Test
    fun `an early light is drawn at once while the page check of the sentence before it is still waiting`() = runTest {
        val held = HeldPageCheck()
        launch { held.follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000) }
        runCurrent()
        assertEquals(listOf("draw:s1"), held.calls, "precondition: the old sentence is drawn and its page check waits")

        val early = launch { held.follower.showEarly(sentence("one", "s2")) }
        runCurrent()

        assertTrue(early.isCompleted, "the early light waited for the page check of the sentence before: ${held.calls}")
        assertEquals("highlight:s2:drawn=false", held.calls.last())
        held.gate.complete(true)
        runCurrent()
    }

    @Test
    fun `a sentence whose page check was still waiting does not draw after the early light`() = runTest {
        val held = HeldPageCheck()
        launch { held.follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000) }
        runCurrent()
        launch { held.follower.showEarly(sentence("one", "s2")) }
        runCurrent()
        val before = held.calls.size

        held.gate.complete(true) // the page answers late
        runCurrent()

        assertEquals(emptyList(), held.calls.drop(before), "the sentence before landed after the early light: ${held.calls}")
    }

    @Test
    fun `a page drawn again while its page check waits does not put the old sentence back over the early light`() = runTest {
        val calls = mutableListOf<String>()
        val slow = CompletableDeferred<Boolean>()
        var checks = 0
        val follower = ReadAloudPageFollower(
            isOnPage = { if (++checks == 1) true else slow.await() },
            draw = { calls += "draw:${it.fragments!!.single()}" },
            clear = { calls += "clear" },
            highlight = { locator, _, _, _, drawn -> calls += "highlight:${locator.fragments!!.single()}:drawn=$drawn" },
        )
        follower.onSentence(sentence("one", "s1"), pageHref = "one", durationMs = 1_000)
        launch { follower.redraw(refollow = true, reading = { true }) } // rotated: asks the page where s1 is, and waits
        runCurrent()
        launch { follower.showEarly(sentence("one", "s2")) }
        runCurrent()
        val before = calls.size

        slow.complete(true)
        runCurrent()

        assertEquals(emptyList(), calls.drop(before), "an older sentence was drawn over the early light: $calls")
    }

    @Test
    fun `the sentence the voice starts after an early light is drawn as before`() = runTest {
        val held = HeldPageCheck()
        held.gate.complete(true)
        held.follower.showEarly(sentence("one", "s2"))
        held.calls.clear()

        held.follower.onSentence(sentence("one", "s2"), pageHref = "one", durationMs = 1_000)

        assertEquals(listOf("draw:s2", "highlight:s2:drawn=true"), held.calls)
    }
}
