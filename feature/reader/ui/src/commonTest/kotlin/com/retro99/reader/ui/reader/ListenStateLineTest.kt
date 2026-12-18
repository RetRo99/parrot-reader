package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

/** The Listen dock's state and its one line of words (R1; fixes QA-BUG-0582: the label never flips). */
class ListenStateLineTest {
    private val words = ListenWords(
        listenFromHere = "Listen from here",
        naturalVoice = "natural voice",
        phoneVoice = "phone voice",
        readyOffline = "ready offline",
        narration = "narrated audio",
        starting = "Starting $LISTEN_GAP…",
        playing = "Playing",
        playingOffline = "Playing offline",
        paused = "Paused",
        cantStart = "Can’t start $LISTEN_GAP",
    )
    private val ava = ListenVoice("Ava", natural = true, readyOffline = true)

    private fun line(
        state: ListenState,
        voice: ListenVoice = ava,
        speed: String? = null,
        remaining: String? = null,
        position: String? = null,
        reason: String? = null,
    ) = listenStateLine(state, words, voice, "Chapter XVII", speed, remaining, position, reason)

    @Test fun idleSaysListenFromHereAndTheVoice() {
        assertEquals(ListenLine(ListenState.IDLE, "Listen from here", "Ava · natural voice · ready offline"), line(ListenState.IDLE))
    }

    @Test fun idleWithAPhoneVoiceThatNeedsTheInternetSaysSo() {
        val phone = ListenVoice("System voice", natural = false, readyOffline = false)
        assertEquals("System voice · phone voice", line(ListenState.IDLE, phone).text)
    }

    @Test fun idleOnANarratedBookNamesNoVoice() {
        assertEquals("narrated audio", line(ListenState.IDLE, ListenVoice(null, natural = false, readyOffline = true)).text)
    }

    @Test fun loadingNamesTheVoiceAndKeepsTheChapterTitle() {
        assertEquals(ListenLine(ListenState.LOADING, "Chapter XVII", "Starting Ava…"), line(ListenState.LOADING))
    }

    @Test fun playingTellsSpeedAndTimeLeft() {
        assertEquals(
            ListenLine(ListenState.PLAYING, "Chapter XVII", "Playing · 1.25× · 12 min left in chapter"),
            line(ListenState.PLAYING, speed = "1.25", remaining = "12 min left in chapter"),
        )
    }

    @Test fun playingLeavesOutWhatIsNotKnownYet() {
        assertEquals("Playing · 1×", line(ListenState.PLAYING, speed = "1").text)
        assertEquals("Playing", line(ListenState.PLAYING).text)
    }

    @Test fun pausedTellsThePlace() {
        assertEquals(
            ListenLine(ListenState.PAUSED, "Chapter XVII", "Paused · sentence 18 of 49"),
            line(ListenState.PAUSED, position = "sentence 18 of 49"),
        )
        assertEquals("Paused", line(ListenState.PAUSED).text)
    }

    @Test fun errorSaysWhatCouldNotStartAndWhy() {
        assertEquals(
            ListenLine(ListenState.ERROR, "Can’t start Ava", "No internet, this chapter isn’t on the phone yet"),
            line(ListenState.ERROR, reason = "No internet, this chapter isn’t on the phone yet"),
        )
    }

    @Test fun errorOnANarratedBookNamesTheNarration() {
        assertEquals("Can’t start narrated audio", line(ListenState.ERROR, ListenVoice(null, false, true)).title)
    }

    @Test fun offlineSaysPlayingOffline() {
        assertEquals(
            ListenLine(ListenState.OFFLINE, "Chapter XVII", "Playing offline · 1.25× · 12 min left in chapter"),
            line(ListenState.OFFLINE, speed = "1.25", remaining = "12 min left in chapter"),
        )
    }

    @Test fun theStateFollowsWhatThePlayerDoes() {
        fun s(listening: Boolean = true, on: Boolean = true, awaiting: Boolean = false, failed: Boolean = false, offline: Boolean = false) =
            listenState(listening, on, awaiting, failed, offline)
        assertEquals(ListenState.IDLE, s(listening = false, on = false))
        assertEquals(ListenState.LOADING, s(awaiting = true))
        assertEquals(ListenState.PLAYING, s())
        assertEquals(ListenState.OFFLINE, s(offline = true))
        assertEquals(ListenState.PAUSED, s(on = false))
        assertEquals(ListenState.ERROR, s(listening = false, on = false, failed = true))
        assertEquals(ListenState.ERROR, s(on = false, failed = true))
        // A failure that is still on screen does not hide a new attempt that has started or plays.
        assertEquals(ListenState.LOADING, s(awaiting = true, failed = true))
        assertEquals(ListenState.PLAYING, s(failed = true))
        // Offline matters only while audio plays; loading and paused say what they are.
        assertEquals(ListenState.LOADING, s(awaiting = true, offline = true))
        assertEquals(ListenState.PAUSED, s(on = false, offline = true))
    }

    @Test fun theLabelDoesNotChangeWithStateButTheLineDoes() {
        val lines = ListenState.entries.map { line(it, speed = "1", remaining = "1 min left in chapter", position = "sentence 1 of 2", reason = "x") }
        // Every live state keeps the chapter title; only idle and error name something else.
        assertEquals(listOf("Chapter XVII"), lines.filter { it.state in setOf(ListenState.LOADING, ListenState.PLAYING, ListenState.PAUSED, ListenState.OFFLINE) }.map { it.title }.distinct())
        assertEquals(ListenState.entries.size, lines.map { it.text }.distinct().size)
    }
}

/** The error's fix button: which voice "Use phone voice" picks. */
class PhoneVoiceForTest {
    private fun voice(id: String, locale: String, neural: Boolean = false, network: Boolean = false) =
        com.retro99.reader.ui.tts.TtsVoice(id = id, name = id, locale = locale, requiresNetwork = network, isNeural = neural)

    @Test fun picksThePhonesOfflineVoiceInTheBooksLanguage() {
        val voices = listOf(
            voice("ava", "en-US", neural = true), voice("de-net", "de-DE", network = true),
            voice("de-1", "de-DE"), voice("en-1", "en-GB"),
        )
        assertEquals("de-1", phoneVoiceFor(voices, "de")?.id)
        assertEquals("en-1", phoneVoiceFor(voices, "en-US")?.id)
    }

    @Test fun matchesTheLanguageNotTheRegion() {
        assertEquals("fr-ca", phoneVoiceFor(listOf(voice("fr-ca", "fr_CA")), "fr-FR")?.id)
    }

    @Test fun fallsBackToAnyPhoneVoiceWhenNoneSpeaksTheLanguage() {
        assertEquals("en-1", phoneVoiceFor(listOf(voice("ava", "it-IT", neural = true), voice("en-1", "en-GB")), "it")?.id)
    }

    @Test fun nullWhenThePhoneHasNoVoiceOfItsOwn() {
        assertEquals(null, phoneVoiceFor(listOf(voice("ava", "en-US", neural = true), voice("net", "en-US", network = true)), "en"))
        assertEquals(null, phoneVoiceFor(emptyList(), null))
    }
}
