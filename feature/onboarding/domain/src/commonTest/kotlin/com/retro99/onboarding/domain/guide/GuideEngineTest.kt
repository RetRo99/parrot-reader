package com.retro99.onboarding.domain.guide

import com.retro99.analytics.api.OnboardingAnalyticsEvent
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Rules 1 to 6 of the hand-off, one test each. */
class GuideEngineTest {
    private val prefs = InMemoryPreferences()
    private val analytics = RecordingAnalytics()
    private val library = setOf("continue", "voice-card", "add", "connect-row")
    private val reader = setOf("rd-zones", "toc", "look", "listen", "rd-highlight")

    private fun TestScope.engine(env: GuideEnv = GuideEnv(), store: GuideStore = GuideStore(prefs)) =
        GuideEngine(store, analytics, this).also { it.setEnv(env) }

    private val sent get() = analytics.events.filterIsInstance<OnboardingAnalyticsEvent>()
    private fun named(n: String) = sent.filter { it.name == n }
    private fun TestScope.settle() { advanceTimeBy(500); runCurrent() }
    private fun GuideEngine.id() = current.value?.tip?.id

    @Test
    fun `a tip shows only after the 450 ms delay`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library")
        advanceTimeBy(440); runCurrent()
        assertNull(e.id())
        advanceTimeBy(20); runCurrent()
        assertEquals("lib-open", e.id())
    }

    @Test
    fun `E-ink shows a tip at once with no delay`() = runTest {
        val e = engine(GuideEnv(GuideMode.Eink)).also { it.setAnchors(library) }
        e.event("enter:library")
        runCurrent()
        assertEquals("lib-open", e.id())
    }

    @Test
    fun `one tip at a time and the others are not queued`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library"); settle()
        e.event("enter:library"); e.event("enter:library"); settle()
        assertEquals("lib-open", e.id())
        e.dismiss(DismissHow.GotIt); settle()
        assertNull(e.id())
        assertEquals(1, named("tip_shown").size)
        // no event fires after dismissing, so the second visit's lib-add never queued up behind it
        settle()
        assertNull(e.id())
    }

    @Test
    fun `a tip is seen the moment it shows even if the app is killed`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library"); settle()
        assertEquals(1, e.seenCount.value)
        val again = engine().also { it.setAnchors(library) }
        assertEquals(1, again.seenCount.value)
        again.event("enter:library"); settle()
        assertNotEqualsLibOpen(again)
    }

    private fun assertNotEqualsLibOpen(e: GuideEngine) = assertTrue(e.id() != "lib-open")

    @Test
    fun `a doneOn event retires an unseen tip without showing it`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("open:book")
        e.event("enter:library"); settle()
        assertTrue(e.id() != "lib-open")
        val skipped = named("tip_skipped")
        assertEquals("lib_open", skipped.single().parameters["tip_id"])
        assertEquals("already_did_it", skipped.single().parameters["tip_reason"])
        assertEquals(Seen.DidIt, GuideStore(prefs).load().seen["lib-open"])
    }

    @Test
    fun `using the feature while its tip shows closes it with did_it`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("enter:reader"); settle()
        assertEquals("rd-zones", e.id())
        e.event("controls:toggled")
        assertNull(e.id())
        assertEquals("did_it", named("tip_dismissed").single().parameters["tip_how"])
        assertEquals(Seen.DidIt, GuideStore(prefs).load().seen["rd-zones"])
    }

    @Test
    fun `dismiss records the way it was closed`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library"); settle()
        e.dismiss(DismissHow.Esc)
        assertNull(e.id())
        assertEquals("esc", named("tip_dismissed").single().parameters["tip_how"])
        assertEquals(Seen.Dismissed, GuideStore(prefs).load().seen["lib-open"])
    }

    @Test
    fun `shown records trigger screen mode and platform`() = runTest {
        val e = engine(GuideEnv(GuideMode.Night, GuidePlatform.Land)).also { it.setAnchors(library) }
        e.event("enter:library"); settle()
        assertEquals(
            mapOf("tip_id" to "lib_open", "trigger" to "enter_library", "screen" to "library", "mode" to "night", "tip_platform" to "land"),
            named("tip_shown").single().parameters,
        )
    }

    @Test
    fun `turning tips off hides the tip at once and nothing shows after`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library"); settle()
        e.setTipsOn(false, "settings")
        assertNull(e.id())
        assertFalse(e.tipsOn.value)
        assertEquals("tips_off", named("tip_dismissed").single().parameters["tip_how"])
        assertEquals(false, named("tips_toggled").single().parameters["is_enabled"])
        e.event("enter:library"); settle()
        assertNull(e.id())
    }

    @Test
    fun `turning tips back on keeps what was seen`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library"); settle()
        e.setTipsOn(false, "settings"); e.setTipsOn(true, "settings")
        assertEquals(1, e.seenCount.value)
        e.event("enter:library"); settle()
        assertTrue(e.id() != "lib-open")
    }

    @Test
    fun `Turn off tips inside a tip switches all tips off`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library"); settle()
        e.turnOffFromTip()
        assertFalse(e.tipsOn.value)
        assertEquals("hint", named("tips_toggled").single().parameters["source"])
        assertFalse(GuideStore(prefs).load().tipsOn)
    }

    @Test
    fun `reset clears seen and counters and turns tips on`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library"); settle(); e.dismiss(DismissHow.GotIt)
        e.setTipsOn(false, "settings")
        e.reset("settings")
        assertTrue(e.tipsOn.value)
        assertEquals(0, e.seenCount.value)
        assertEquals(GuideState(), GuideStore(prefs).load())
        assertEquals("settings", named("tips_reset").single().parameters["screen"])
        e.event("enter:library"); settle()
        assertEquals("lib-open", e.id())
    }

    @Test
    fun `counters are kept per install and survive a restart`() = runTest {
        engine().event("controls")
        engine().event("controls")
        assertEquals(2, GuideStore(prefs).load().n["controls"])
    }

    @Test
    fun `rd-look waits for the second controls show`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("controls"); settle()
        assertTrue(e.id() != "rd-look")
        e.dismiss(DismissHow.GotIt)
        e.event("controls"); settle()
        assertTrue(e.id() == "rd-look" || e.id() == "rd-toc")
    }

    @Test
    fun `controls the first time teach the contents button`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("controls"); settle()
        assertEquals("rd-toc", e.id())
    }

    @Test
    fun `session counter does not reach the install store`() = runTest {
        val e = engine()
        repeat(8) { e.event("sentence") }
        assertEquals(null, GuideStore(prefs).load().n["session:sentence"])
    }

    @Test
    fun `a tip whose anchor is not on screen waits and then gives up`() = runTest {
        val e = engine()
        e.event("enter:library"); settle()
        assertNull(e.id())
        e.setAnchors(library); settle()
        assertEquals("lib-open", e.id())
    }

    @Test
    fun `a tip closes when its anchor leaves the screen`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library"); settle()
        e.setAnchors(emptySet())
        assertNull(e.id())
        // QA-BUG-2710: develop sent left_screen on a loss and still does; the tip just stays unseen
        assertEquals(listOf("left_screen"), named("tip_dismissed").map { it.parameters["tip_how"] })
        assertTrue(e.willTeach("lib-open"))
    }

    @Test
    fun `a tip whose anchor vanished is not seen and returns first when the anchor is back`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("controls"); settle()
        assertEquals("rd-toc", e.id())
        e.setAnchors(setOf("rd-zones")); settle()
        assertNull(e.id())
        assertTrue(e.willTeach("rd-toc"))
        assertEquals(0, e.seenCount.value)
        e.setAnchors(reader)
        e.event("controls"); settle()
        assertEquals("rd-toc", e.id())
        assertEquals(2, named("tip_shown").size)
    }

    @Test
    fun `a tap elsewhere that closes a tip marks it seen and sends tip_dismissed with how tap`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("controls"); settle()
        assertEquals("rd-toc", e.id())
        e.dismiss(DismissHow.Tap)
        e.setAnchors(emptySet()) // the same tap hides the bars
        assertNull(e.id())
        assertFalse(e.willTeach("rd-toc"))
        assertEquals(1, e.seenCount.value)
        assertEquals(listOf("tap"), named("tip_dismissed").map { it.parameters["tip_how"] })
    }

    @Test
    fun `a tap on the bars dismisses a mark tip but never a one-line hint`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("enter:reader"); settle()
        assertEquals("rd-zones", e.id())
        e.dismissMarkByTap()
        assertEquals("rd-zones", e.id())
        e.dismiss(DismissHow.GotIt)
        e.event("controls"); settle()
        assertEquals("rd-toc", e.id())
        e.dismissMarkByTap()
        assertNull(e.id())
        assertFalse(e.willTeach("rd-toc"))
        assertEquals(listOf("got_it", "tap"), named("tip_dismissed").map { it.parameters["tip_how"] })
    }

    @Test
    fun `a tip lost three times is given up as seen with left_screen`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        repeat(3) {
            assertTrue(e.willTeach("rd-toc"), "loss $it")
            e.event("controls"); settle()
            assertEquals("rd-toc", e.id())
            e.setAnchors(emptySet()); e.setAnchors(reader)
        }
        assertFalse(e.willTeach("rd-toc"))
        assertEquals(List(3) { "left_screen" }, named("tip_dismissed").map { it.parameters["tip_how"] })
    }

    @Test
    fun `a lost tip keeps sorting first and its count after a restart`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("controls"); settle()
        e.dismiss(DismissHow.GotIt)
        e.event("controls"); settle()
        assertEquals("rd-look", e.id())
        e.setAnchors(emptySet())
        val again = engine().also { it.setAnchors(reader) }
        again.event("controls"); settle()
        assertEquals("rd-look", again.id())
        assertEquals(mapOf("rd-look" to 1), GuideStore(prefs).load().lost)
    }

    @Test
    fun `a lost tip survives a restart as unseen`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("controls"); settle()
        e.setAnchors(emptySet())
        val again = engine().also { it.setAnchors(reader) }
        assertTrue(again.willTeach("rd-toc"))
    }

    @Test
    fun `a lost tip comes before one registered ahead of it`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("controls"); settle()
        e.dismiss(DismissHow.GotIt)
        e.event("controls"); settle()
        assertEquals("rd-look", e.id())
        e.setAnchors(emptySet())
        e.setAnchors(reader)
        e.event("controls"); settle()
        assertEquals("rd-look", e.id())
    }

    @Test
    fun `tips seen through stay seen`() = runTest {
        for (how in listOf(DismissHow.GotIt, DismissHow.Close, DismissHow.Esc, DismissHow.DidIt)) {
            val e = engine(store = GuideStore(InMemoryPreferences())).also { it.setAnchors(reader) }
            e.event("controls"); settle()
            e.dismiss(how)
            assertFalse(e.willTeach("rd-toc"), how.id)
        }
        val e = engine(store = GuideStore(InMemoryPreferences())).also { it.setAnchors(reader) }
        e.event("controls"); settle()
        e.event("toc")
        assertFalse(e.willTeach("rd-toc"))
    }

    @Test
    fun `willTeach is true only for unseen tips while tips are on`() = runTest {
        val e = engine()
        assertTrue(e.willTeach("rd-zones"))
        e.setTipsOn(false, "settings")
        assertFalse(e.willTeach("rd-zones"))
    }

    @Test
    fun `upgraded installs get no tip at all`() = runTest {
        val store = GuideStore(prefs).also { it.initOnce(installLooksUsed = true) }
        val e = engine(store = store).also { it.setAnchors(reader + library) }
        e.event("enter:reader"); settle()
        e.event("enter:library"); settle()
        e.event("controls"); settle()
        assertNull(e.id())
        assertFalse(e.willTeach("rd-zones"))
        assertFalse(e.willTeach("rd-toc"))
    }

    @Test
    fun `initOnce after the engine is built keeps the pre-marks through the first event`() = runTest {
        val store = GuideStore(prefs)
        val e = engine(store = store).also { it.setAnchors(library) }
        store.initOnce(installLooksUsed = true)
        e.event("enter:library"); settle()
        assertNull(e.id())
        assertEquals(GuideRegistry.ids, store.load().seen.keys)
        assertFalse(e.willTeach("lib-open"))
    }

    @Test
    fun `a second event during the delay does not drop the pending tip`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library")
        advanceTimeBy(200); runCurrent()
        e.event("voice:ready")
        advanceTimeBy(300); runCurrent()
        assertEquals("lib-open", e.id())
    }

    @Test
    fun `a different trigger during the delay is still looked at when the first one resolves`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("enter:reader")
        advanceTimeBy(100); runCurrent()
        e.event("controls"); e.event("controls:toggled") // the person shows the controls: the tap zones need no hint
        advanceTimeBy(900); runCurrent()
        assertEquals("rd-toc", e.id())
    }

    @Test
    fun `tips off in the store is read before any event`() = runTest {
        val store = GuideStore(prefs)
        val e = engine(store = store)
        store.save(GuideState(tipsOn = false, seen = mapOf("lib-open" to Seen.DidIt)))
        assertFalse(e.tipsOn.value)
        assertEquals(1, e.seenCount.value)
    }

    // QA-BUG-2672: + tapped while lib-open shows.
    @Test
    fun `a trigger that fires while a tip shows is looked at when that tip leaves with its screen`() = runTest {
        val e = engine().also { it.setAnchors(library) }
        e.event("enter:library"); settle()
        assertEquals("lib-open", e.id())
        e.event("menu:add") // the Add books page opens over the library: lib-open's cover is gone, the connect row is there
        e.setAnchors(setOf("connect-row")); settle()
        assertEquals("lib-connect", e.id())
    }

    @Test
    fun `a trigger that fired while a tip showed is forgotten when the person closes that tip`() = runTest {
        val e = engine().also { it.setAnchors(library + "connect-row") }
        e.event("enter:library"); settle()
        e.event("menu:add")
        e.dismiss(DismissHow.GotIt); settle()
        assertNull(e.id())
    }

    // QA-BUG-2671: the reader opens with its controls already up.
    @Test
    fun `the controls being up when the reader opens does not retire the tap zones hint`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("enter:reader"); e.event("controls"); settle()
        assertTrue(named("tip_skipped").none { it.parameters["tip_id"] == "rd_zones" })
        assertEquals(null, GuideStore(prefs).load().seen["rd-zones"]?.takeIf { it == Seen.DidIt })
    }

    @Test
    fun `showing the controls again by the person retires the tap zones hint`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("controls:toggled")
        assertEquals(Seen.DidIt, GuideStore(prefs).load().seen["rd-zones"])
    }

    @Test
    fun `the person raising the controls while the tap zones hint shows moves on to the contents tip`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("enter:reader"); settle()
        assertEquals("rd-zones", e.id())
        e.event("controls:toggled"); e.event("controls"); settle()
        assertEquals("rd-toc", e.id())
    }

    @Test
    fun `a page turn retires the tap zones hint`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("enter:reader"); settle()
        assertEquals("rd-zones", e.id())
        e.event("page"); settle()
        assertNull(e.id())
    }

    @Test
    fun `a ready Home card does not qualify the reader Listen tip`() = runTest {
        val e = engine().also { it.setAnchors(reader); it.setVoiceReady(true) }
        e.event("toc")
        e.event("look")
        repeat(3) {
            e.event("controls:toggled")
            e.event("controls")
            settle()
        }
        assertNull(e.id())
    }

    @Test
    fun `the open reader can become ready after three reveals without another tap`() = runTest {
        val e = engine().also { it.setAnchors(reader); it.setVoiceReady(false) }
        e.event("toc")
        e.event("look")
        repeat(3) {
            e.event("controls:toggled")
            e.event("controls")
            settle()
        }
        assertNull(e.id())
        e.setReaderPlaybackReady(true)
        settle()
        assertEquals("rd-listen", e.id())
        e.event("listen")
        e.setReaderPlaybackReady(false)
        e.setReaderPlaybackReady(true)
        settle()
        assertNull(e.id())
    }

    @Test
    fun `compact settings tips wait for the inline note and both controls`() = runTest {
        val e = engine().also { it.setAnchors(setOf("speed")) }
        repeat(2) { e.event("play"); settle() }
        assertNull(e.id())
        e.setAnchors(setOf("speed", "player-inline"))
        settle()
        assertNull(e.id())
        e.setAnchors(setOf("speed", "player-inline", "play"))
        settle()
        assertEquals("pl-speed", e.id())
    }

    // Player tips.
    @Test
    fun `persistent controls earn Listen after the earlier tip clears`() = runTest {
        val e = engine().also { it.setAnchors(reader) }
        e.event("enter:reader"); settle()
        assertEquals("rd-zones", e.id())
        e.setReaderPlaybackReady(true, controlsPersistent = true); settle()
        assertEquals("rd-zones", e.id())
        e.dismiss(DismissHow.GotIt); settle()
        assertEquals("rd-listen", e.id())
        e.event("listen")
        e.setReaderPlaybackReady(false)
        e.setReaderPlaybackReady(true, controlsPersistent = true); settle()
        assertNull(e.id())
    }

    @Test
    fun `scrolling a compact settings control out of view leaves its note open`() = runTest {
        val e = engine().also { it.setAnchors(player); it.setPlaying(true) }
        e.event("play"); e.event("play"); settle()
        assertEquals("pl-speed", e.id())
        e.setAnchors(setOf("play", "player-inline"))
        assertEquals("pl-speed", e.id())
        e.setAnchors(emptySet())
        assertNull(e.id())
    }

    private val player = setOf("play", "back", "speed", "voice", "sleep", "pl-follow", "player-inline")

    @Test
    fun `opening the player while paused points at play and pause`() = runTest {
        val e = engine().also { it.setAnchors(player) }
        e.event("enter:player"); settle()
        assertEquals("pl-play", e.id())
    }

    @Test
    fun `opening the player while it is playing teaches nothing about play`() = runTest {
        val e = engine().also { it.setAnchors(player); it.setPlaying(true) }
        e.event("enter:player"); settle()
        assertNull(e.id())
    }

    @Test
    fun `the first pause points at the back one sentence button`() = runTest {
        val e = engine().also { it.setAnchors(player) }
        e.event("pause"); settle()
        assertEquals("pl-back", e.id())
    }

    @Test
    fun `speed shows on the second play and voice waits for the next session`() = runTest {
        val e = engine().also { it.setAnchors(player) }
        e.event("play"); settle()
        assertNull(e.id())
        e.event("play"); settle()
        assertEquals("pl-speed", e.id())
        e.dismiss(DismissHow.GotIt)
        e.event("play"); settle()
        assertNull(e.id())
        val next = engine().also { it.setAnchors(player) }
        next.event("play"); settle()
        assertEquals("pl-voice", next.id())
    }

    @Test
    fun `at most one player tip shows in an app session`() = runTest {
        val e = engine().also { it.setAnchors(player) }
        e.event("enter:player"); settle()
        assertEquals("pl-play", e.id())
        e.dismiss(DismissHow.GotIt)
        e.event("pause"); e.event("sentence"); e.event("sentence"); e.event("play"); e.event("play"); e.event("play"); settle()
        assertNull(e.id())
        repeat(10) { e.event("sentence") }; settle()
        assertNull(e.id())
        // The next session may show one more.
        val next = engine().also { it.setAnchors(player) }
        next.event("pause"); settle()
        assertEquals("pl-back", next.id())
    }

    @Test
    fun `the player budget does not hold back reader or library tips`() = runTest {
        val e = engine().also { it.setAnchors(player + reader + library) }
        e.event("enter:player"); settle()
        e.dismiss(DismissHow.GotIt)
        e.event("enter:library"); settle()
        assertTrue(e.id() != null)
    }

    @Test
    fun `showing all tips again gives the player its one tip back`() = runTest {
        val e = engine().also { it.setAnchors(player) }
        e.event("enter:player"); settle()
        e.dismiss(DismissHow.GotIt)
        e.reset("settings")
        e.event("enter:player"); settle()
        assertEquals("pl-play", e.id())
    }

    @Test
    fun `the follow line shows on the second sentence`() = runTest {
        val e = engine().also { it.setAnchors(player) }
        e.event("sentence"); settle()
        assertNull(e.id())
        e.event("sentence"); settle()
        assertEquals("pl-follow", e.id())
    }

    @Test
    fun `the sleep timer tip shows after eight sentences in a session`() = runTest {
        val e = engine().also { it.setAnchors(setOf("sleep", "play", "player-inline")) }
        repeat(7) { e.event("sentence") }; advanceTimeBy(1500); runCurrent()
        assertNull(e.id())
        e.event("sentence"); settle()
        assertEquals("pl-sleep", e.id())
    }

    @Test
    fun `using the sleep timer before its tip retires it`() = runTest {
        val e = engine().also { it.setAnchors(player) }
        e.event("sleep")
        assertEquals(Seen.DidIt, GuideStore(prefs).load().seen["pl-sleep"])
    }

    @Test
    fun `the connect line shows on the first connection`() = runTest {
        val e = engine().also { it.setAnchors(setOf("cn-done")) }
        e.event("connected"); settle()
        assertEquals("cn-done", e.id())
    }
}
