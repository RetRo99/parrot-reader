package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.LocatorState
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0724: Play after a pause resumes where the voice stopped; only a deliberate jump moves the start. */
class PausedPlayStartTest {

    private fun spot(href: String, progression: Double? = null) = LocatorState(
        href = href, type = "application/xhtml+xml", title = null, progression = progression,
        position = null, totalProgression = null, fragments = null,
    )

    private val rule = PausedPlayStart()

    @Test
    fun `a swipe within the chapter leaves the start at the paused sentence`() {
        rule.navigated(NavigationKind.SWIPE, spot("c1.xhtml", 0.4), heldAt = "c1.xhtml")
        val page = spot("c1.xhtml", 0.4)
        assertEquals(PlayStart.ResumeVoice("c1.xhtml", page), rule.playStart(heldAt = "c1.xhtml", page = page))
    }

    @Test
    fun `a swipe into the next chapter leaves the start in the paused chapter`() {
        rule.navigated(NavigationKind.SWIPE, spot("c2.xhtml", 0.0), heldAt = "c1.xhtml")
        assertEquals(PlayStart.ResumeVoice("c1.xhtml", spot("c2.xhtml", 0.0)), rule.playStart(heldAt = "c1.xhtml", page = spot("c2.xhtml", 0.0)))
    }

    @Test
    fun `swipes through many chapters leave the start in the paused chapter`() {
        listOf("c2.xhtml", "c3.xhtml", "c4.xhtml", "c3.xhtml", "c5.xhtml").forEach { href ->
            rule.navigated(NavigationKind.SWIPE, spot(href, 0.5), heldAt = "c1.xhtml")
        }
        assertEquals(PlayStart.ResumeVoice("c1.xhtml", spot("c5.xhtml", 0.5)), rule.playStart(heldAt = "c1.xhtml", page = spot("c5.xhtml", 0.5)))
    }

    @Test
    fun `a jump through Contents moves the start to where it landed`() {
        rule.navigated(NavigationKind.JUMP, spot("c3.xhtml", 0.0), heldAt = "c1.xhtml")
        assertEquals(PlayStart.FromJump(spot("c3.xhtml", 0.0), spot("c3.xhtml", 0.0)), rule.playStart(heldAt = null, page = spot("c3.xhtml", 0.0)))
    }

    @Test
    fun `a jump through search moves the start to the result in its chapter`() {
        rule.navigated(NavigationKind.JUMP, spot("c1.xhtml", 0.8), heldAt = "c1.xhtml")
        assertEquals(PlayStart.FromJump(spot("c1.xhtml", 0.8), spot("c1.xhtml", 0.8)), rule.playStart(heldAt = null, page = spot("c1.xhtml", 0.8)))
    }

    @Test
    fun `swipes after a jump leave the start at the jump`() {
        rule.navigated(NavigationKind.JUMP, spot("c3.xhtml", 0.0), heldAt = "c1.xhtml")
        rule.navigated(NavigationKind.SWIPE, spot("c3.xhtml", 0.3), heldAt = null)
        rule.navigated(NavigationKind.SWIPE, spot("c4.xhtml", 0.0), heldAt = null)
        assertEquals(PlayStart.FromJump(spot("c3.xhtml", 0.0), spot("c4.xhtml", 0.0)), rule.playStart(heldAt = null, page = spot("c4.xhtml", 0.0)))
    }

    @Test
    fun `a landing that reports several places keeps the last before a swipe`() {
        rule.navigated(NavigationKind.JUMP, spot("c3.xhtml", 0.0), heldAt = "c1.xhtml")
        rule.navigated(NavigationKind.JUMP, spot("c3.xhtml", 0.2), heldAt = null)
        rule.navigated(NavigationKind.SWIPE, spot("c4.xhtml", 0.0), heldAt = null)
        assertEquals(PlayStart.FromJump(spot("c3.xhtml", 0.2), spot("c4.xhtml", 0.0)), rule.playStart(heldAt = null, page = spot("c4.xhtml", 0.0)))
    }

    @Test
    fun `a second jump moves the start again`() {
        rule.navigated(NavigationKind.JUMP, spot("c3.xhtml", 0.0), heldAt = "c1.xhtml")
        rule.navigated(NavigationKind.SWIPE, spot("c4.xhtml", 0.0), heldAt = null)
        rule.navigated(NavigationKind.JUMP, spot("c2.xhtml", 0.5), heldAt = null)
        assertEquals(PlayStart.FromJump(spot("c2.xhtml", 0.5), spot("c2.xhtml", 0.5)), rule.playStart(heldAt = null, page = spot("c2.xhtml", 0.5)))
    }

    @Test
    fun `Play when the page never moved resumes the paused sentence`() {
        assertEquals(PlayStart.ResumeVoice("c1.xhtml", spot("c1.xhtml", 0.1)), rule.playStart(heldAt = "c1.xhtml", page = spot("c1.xhtml", 0.1)))
    }

    @Test
    fun `a stop keeps today's behaviour so Play reads the page shown after swipes`() {
        rule.navigated(NavigationKind.SWIPE, spot("c2.xhtml", 0.0), heldAt = null)
        assertEquals(PlayStart.FromPage, rule.playStart(heldAt = null, page = spot("c2.xhtml", 0.0)))
    }

    @Test
    fun `a jump after a stop holds nothing`() {
        rule.navigated(NavigationKind.JUMP, spot("c3.xhtml", 0.0), heldAt = null)
        assertEquals(PlayStart.FromPage, rule.playStart(heldAt = null, page = spot("c3.xhtml", 0.0)))
    }

    @Test
    fun `a reading started after a jump forgets it`() {
        rule.navigated(NavigationKind.JUMP, spot("c3.xhtml", 0.0), heldAt = "c1.xhtml")
        rule.clear()
        assertEquals(PlayStart.FromPage, rule.playStart(heldAt = null, page = spot("c3.xhtml", 0.0)))
    }

    @Test
    fun `a chapter that ends while paused resumes at the next chapter whatever is swiped`() {
        // The voice finished chapter one and waits at "End of ch.": the held place is the next chapter's start.
        rule.navigated(NavigationKind.SWIPE, spot("c1.xhtml", 0.5), heldAt = "c2.xhtml")
        assertEquals(PlayStart.ResumeVoice("c2.xhtml", spot("c1.xhtml", 0.5)), rule.playStart(heldAt = "c2.xhtml", page = spot("c1.xhtml", 0.5)))
    }

    @Test
    fun `a jump while the chapter end waits moves the start`() {
        rule.navigated(NavigationKind.JUMP, spot("c4.xhtml", 0.0), heldAt = "c2.xhtml")
        assertEquals(PlayStart.FromJump(spot("c4.xhtml", 0.0), spot("c4.xhtml", 0.0)), rule.playStart(heldAt = null, page = spot("c4.xhtml", 0.0)))
    }

    @Test
    fun `a jump reported before any page is known holds the first place it lands on`() {
        rule.expectJump() // no page to record yet
        rule.navigated(NavigationKind.JUMP, spot("c3.xhtml", 0.0), heldAt = null) // the landing; the voice's sentence was let go
        rule.navigated(NavigationKind.SWIPE, spot("c4.xhtml", 0.0), heldAt = null)
        assertEquals(PlayStart.FromJump(spot("c3.xhtml", 0.0), spot("c4.xhtml", 0.0)), rule.playStart(heldAt = null, page = spot("c4.xhtml", 0.0)))
    }

    @Test
    fun `a jump expected and then a reading started forgets it`() {
        rule.expectJump()
        rule.clear()
        rule.navigated(NavigationKind.JUMP, spot("c3.xhtml", 0.0), heldAt = null)
        assertEquals(PlayStart.FromPage, rule.playStart(heldAt = null, page = spot("c3.xhtml", 0.0)))
    }
}
