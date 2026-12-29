package com.retro99.onboarding.domain.guide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The hand-off's hint table, row by row. */
class GuideRegistryTest {
    private fun tip(id: String) = assertNotNull(GuideRegistry.byId(id), id)

    @Test
    fun registryHoldsAllSixteenTipsInTheHandOffOrder() {
        assertEquals(
            listOf(
                "lib-open", "lib-voice", "lib-add", "lib-connect",
                "rd-zones", "rd-toc", "rd-look", "rd-highlight", "rd-listen",
                "pl-play", "pl-follow", "pl-back", "pl-speed", "pl-voice", "pl-sleep", "cn-done",
            ),
            GuideRegistry.all.map { it.id },
        )
    }

    @Test
    fun screensKindsAndAnchorsMatchTheTable() {
        fun row(id: String) = tip(id).let { Triple(it.screen, it.kind, it.anchor) }
        assertEquals(Triple("library", TipKind.Mark, "continue"), row("lib-open"))
        assertEquals(Triple("library", TipKind.Mark, "voice-card"), row("lib-voice"))
        assertEquals(Triple("library", TipKind.Mark, "add"), row("lib-add"))
        assertEquals(Triple("library", TipKind.Mark, "connect-row"), row("lib-connect"))
        assertEquals(Triple("reader", TipKind.Line, "rd-zones"), row("rd-zones"))
        assertEquals(Triple("reader", TipKind.Mark, "toc"), row("rd-toc"))
        assertEquals(Triple("reader", TipKind.Mark, "look"), row("rd-look"))
        assertEquals(Triple("reader", TipKind.Line, "rd-highlight"), row("rd-highlight"))
        assertEquals(Triple("reader", TipKind.Mark, "listen"), row("rd-listen"))
        assertEquals(Triple("player", TipKind.Mark, "play"), row("pl-play"))
        assertEquals(Triple("player", TipKind.Line, "pl-follow"), row("pl-follow"))
        assertEquals(Triple("player", TipKind.Mark, "back"), row("pl-back"))
        assertEquals(Triple("player", TipKind.Mark, "speed"), row("pl-speed"))
        assertEquals(Triple("player", TipKind.Mark, "voice"), row("pl-voice"))
        assertEquals(Triple("player", TipKind.Mark, "sleep"), row("pl-sleep"))
        assertEquals(Triple("connect", TipKind.Line, "cn-done"), row("cn-done"))
    }

    @Test
    fun triggersAndRetiredByEventsMatchTheTable() {
        fun row(id: String) = tip(id).let { it.on to it.doneOn }
        assertEquals(listOf("enter:library") to listOf("open:book"), row("lib-open"))
        assertEquals(listOf("voice:ready", "enter:library") to listOf("play", "listen"), row("lib-voice"))
        assertEquals(listOf("enter:library") to listOf("menu:add"), row("lib-add"))
        assertEquals(listOf("menu:add") to listOf("enter:connect"), row("lib-connect"))
        assertEquals(listOf("enter:reader") to listOf("controls:toggled", "page"), row("rd-zones"))
        assertEquals(listOf("controls") to listOf("toc"), row("rd-toc"))
        assertEquals(listOf("controls") to listOf("look"), row("rd-look"))
        assertEquals(listOf("page") to listOf("highlight"), row("rd-highlight"))
        assertEquals(listOf("controls", "reader:playback-ready") to listOf("listen", "play"), row("rd-listen"))
        assertEquals(listOf("enter:player") to listOf("play"), row("pl-play"))
        assertEquals(listOf("sentence") to listOf("jump"), row("pl-follow"))
        assertEquals(listOf("pause") to listOf("back"), row("pl-back"))
        assertEquals(listOf("play") to listOf("speed"), row("pl-speed"))
        assertEquals(listOf("play") to listOf("voice"), row("pl-voice"))
        assertEquals(listOf("sentence") to listOf("sleep"), row("pl-sleep"))
        assertEquals(listOf("connected") to emptyList(), row("cn-done"))
    }

    @Test
    fun libraryOpenTipOnlyBeforeAnyBookWasOpened() {
        assertTrue(tip("lib-open").condition(TipContext()))
        assertFalse(tip("lib-open").condition(TipContext(n = mapOf("open:book" to 1))))
    }

    @Test
    fun libraryAddTipFromTheSecondVisit() {
        assertFalse(tip("lib-add").condition(TipContext(n = mapOf("enter:library" to 1))))
        assertTrue(tip("lib-add").condition(TipContext(n = mapOf("enter:library" to 2))))
    }

    @Test
    fun voiceTipNeedsAReadyVoiceAndABookOpenedOnce() {
        val opened = mapOf("open:book" to 1)
        assertFalse(tip("lib-voice").condition(TipContext(n = opened, voiceReady = false)))
        assertFalse(tip("lib-voice").condition(TipContext(voiceReady = true)))
        assertTrue(tip("lib-voice").condition(TipContext(n = opened, voiceReady = true)))
    }

    @Test
    fun readerLookTipOnlyFromTheSecondControlsShow() {
        assertFalse(tip("rd-look").condition(TipContext(n = mapOf("controls" to 1))))
        assertTrue(tip("rd-look").condition(TipContext(n = mapOf("controls" to 2))))
    }

    @Test
    fun readerHighlightTipOnlyFromTheSecondPageTurn() {
        assertFalse(tip("rd-highlight").condition(TipContext(n = mapOf("page" to 1))))
        assertTrue(tip("rd-highlight").condition(TipContext(n = mapOf("page" to 2))))
    }

    @Test
    fun readerListenTipRequiresThreeGenuineRevealsAndReaderPlayback() {
        assertFalse(tip("rd-listen").condition(TipContext(n = mapOf("controls:toggled" to 3), voiceReady = true)))
        assertFalse(tip("rd-listen").condition(TipContext(n = mapOf("controls" to 3, "controls:toggled" to 2), readerPlaybackReady = true)))
        assertTrue(tip("rd-listen").condition(TipContext(n = mapOf("controls:toggled" to 3), readerPlaybackReady = true)))
    }

    @Test
    fun playerTipsFollowTheirCounters() {
        assertTrue(tip("pl-play").condition(TipContext(playing = false)))
        assertFalse(tip("pl-play").condition(TipContext(playing = true)))
        assertFalse(tip("pl-follow").condition(TipContext(n = mapOf("sentence" to 1))))
        assertTrue(tip("pl-follow").condition(TipContext(n = mapOf("sentence" to 2))))
        assertFalse(tip("pl-speed").condition(TipContext(n = mapOf("play" to 1))))
        assertTrue(tip("pl-speed").condition(TipContext(n = mapOf("play" to 2))))
        assertFalse(tip("pl-voice").condition(TipContext(n = mapOf("play" to 2))))
        assertTrue(tip("pl-voice").condition(TipContext(n = mapOf("play" to 3))))
    }

    @Test
    fun sleepTipCountsSentencesInTheSessionNotTheInstall() {
        assertFalse(tip("pl-sleep").condition(TipContext(n = mapOf("sentence" to 50), session = mapOf("sentence" to 7))))
        assertTrue(tip("pl-sleep").condition(TipContext(session = mapOf("sentence" to 8))))
    }
}
