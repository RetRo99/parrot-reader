package com.retro99.reader.ui.reader

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderListeningStartTest {
    @Test
    fun `Play on an empty opening chapter reaches the controller exactly once before availability`() = runTest {
        var playbackRequests = 0
        val controller = object : com.retro99.reader.ui.navigator.TtsController by FakeTtsController(hasText = false) {
            override fun togglePlayback() { playbackRequests++ }
        }
        val setup = RecordedSetup()
        backgroundScope.launch {
            ReaderTtsSetup(
                controller, MutableStateFlow(locatorAt("cover.xhtml")),
                { ReaderTtsSetupSettings(null, false) }, { false }, setup.actions,
            ).run(keepNarrationActive = false)
        }
        runCurrent()
        assertFalse(setup.isReadAloudAvailable)
        var enabled = 0
        var entered = 0
        ReaderListeningStart({ enabled++ }, { entered++ }, controller::togglePlayback).start(
            ListenSource.DEVICE_VOICE, false, setup.isReadAloudAvailable,
            setup.voices.orEmpty().isNotEmpty(), false, false, true,
        )
        assertEquals(1, playbackRequests, "Play must reach the controller even before page availability")
        assertEquals(1, enabled)
        assertEquals(1, entered)
    }

    @Test
    fun `recorded narration keeps its playback and does not enable device voice`() {
        val calls = mutableListOf<String>()
        starter(calls).start(ListenSource.NARRATION, true, false, true, false, false, true)
        assertEquals(listOf("listen", "play"), calls)
    }

    @Test
    fun `a book not set up for read aloud still does nothing`() {
        val calls = mutableListOf<String>()
        starter(calls).start(ListenSource.DEVICE_VOICE, false, false, false, false, false, true)
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `a Play pressed before the voices are listed starts once they are`() {
        val calls = mutableListOf<String>()
        val start = starter(calls)
        start.start(ListenSource.DEVICE_VOICE, false, false, false, false, false, true)
        assertEquals(emptyList(), calls)

        start.ready(ListenSource.DEVICE_VOICE, false, false, true, false, false)

        assertEquals(listOf("enable", "listen", "play"), calls)
    }

    @Test
    fun `voices arriving with no Play pressed start nothing`() {
        val calls = mutableListOf<String>()
        starter(calls).ready(ListenSource.DEVICE_VOICE, false, true, true, true, false)
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `opening listening without autoplay or while already playing never toggles playback`() {
        val calls = mutableListOf<String>()
        starter(calls).start(ListenSource.DEVICE_VOICE, false, true, true, true, false, false)
        starter(calls).start(ListenSource.DEVICE_VOICE, false, true, true, true, true, true)
        assertEquals(listOf("listen", "listen"), calls)
    }

    @Test
    fun `device voice on a narration book does not change the saved enabled setting`() {
        val calls = mutableListOf<String>()
        starter(calls).start(ListenSource.DEVICE_VOICE, true, true, true, false, false, true)
        assertEquals(listOf("listen", "play"), calls)
    }

    private var clock = 0L

    @Test
    fun `a Play pressed on a book that opens on a cover does not start reading minutes later`() {
        val calls = mutableListOf<String>()
        val start = starter(calls)
        clock = 100
        start.start(ListenSource.DEVICE_VOICE, false, false, false, false, false, true)

        clock = 100 + 3 * 60_000L // the reader pages to the first text
        start.ready(ListenSource.DEVICE_VOICE, false, true, true, false, false)

        assertEquals(emptyList(), calls)
    }

    @Test
    fun `a Play pressed and then Stop does not start when the setup is done`() {
        val calls = mutableListOf<String>()
        val start = starter(calls)
        start.start(ListenSource.DEVICE_VOICE, false, false, false, false, false, true)

        start.cancelEarlyPlay()
        start.ready(ListenSource.DEVICE_VOICE, false, true, true, false, false)

        assertEquals(emptyList(), calls)
    }

    @Test
    fun `a Play pressed and then another source chosen does not start the voice later`() {
        val calls = mutableListOf<String>()
        val start = starter(calls)
        start.start(ListenSource.DEVICE_VOICE, false, false, false, false, false, true)

        start.ready(ListenSource.NARRATION, true, true, true, false, false)
        start.ready(ListenSource.DEVICE_VOICE, true, true, true, false, false)

        assertEquals(emptyList(), calls)
    }

    @Test
    fun `a Play pressed right after the book opened still starts when the setup is quick`() {
        val calls = mutableListOf<String>()
        val start = starter(calls)
        clock = 100
        start.start(ListenSource.DEVICE_VOICE, false, false, false, false, false, true)

        clock = 100 + 1_500
        start.ready(ListenSource.DEVICE_VOICE, false, true, true, false, false)

        assertEquals(listOf("enable", "listen", "play"), calls)
    }

    @Test
    fun `a Play pressed right after the book opened starts when the setup takes twelve seconds`() {
        val calls = mutableListOf<String>()
        val start = starter(calls)
        clock = 300
        start.start(ListenSource.DEVICE_VOICE, false, false, false, false, false, true)

        clock = 12_300
        start.ready(ListenSource.DEVICE_VOICE, false, true, true, false, false)

        assertEquals(listOf("enable", "listen", "play"), calls, "a slow phone lost the press")
    }

    @Test
    fun `starting device voice that needs download enables read aloud and opens voice settings without playing`() {
        val calls = mutableListOf<String>()
        starter(calls).start(
            source = ListenSource.DEVICE_VOICE,
            hasNarration = false,
            readAloudAvailable = true,
            voicesLoaded = true,
            readAloudEnabled = false,
            isPlaying = false,
            autoPlay = true,
            voiceNeedsSetup = true,
        )
        assertEquals(listOf("enable", "voiceSettings"), calls)
    }

    @Test
    fun `starting already enabled device voice that needs download opens voice settings without playing`() {
        val calls = mutableListOf<String>()
        starter(calls).start(
            source = ListenSource.DEVICE_VOICE,
            hasNarration = false,
            readAloudAvailable = true,
            voicesLoaded = true,
            readAloudEnabled = true,
            isPlaying = false,
            autoPlay = true,
            voiceNeedsSetup = true,
        )
        assertEquals(listOf("voiceSettings"), calls)
    }

    @Test
    fun `an early Play whose voice needs download opens voice settings when setup completes`() {
        val calls = mutableListOf<String>()
        val start = starter(calls)
        clock = 100
        start.start(ListenSource.DEVICE_VOICE, false, false, false, false, false, true)

        clock = 500
        start.ready(
            source = ListenSource.DEVICE_VOICE,
            hasNarration = false,
            readAloudAvailable = true,
            voicesLoaded = true,
            readAloudEnabled = false,
            isPlaying = false,
            voiceNeedsSetup = true,
        )
        assertEquals(listOf("enable", "voiceSettings"), calls)
    }

    private fun starter(calls: MutableList<String>) = ReaderListeningStart(
        { calls += "enable" }, { calls += "listen" }, { calls += "play" }, nowMs = { clock },
        openVoiceSettings = { calls += "voiceSettings" },
    )
}
