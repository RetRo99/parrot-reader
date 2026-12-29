package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.MediaPlaybackController
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * The second half of design decision 3: where "playback waited for synthesis" is reported.
 * It is `TtsReadAloudEngine.getOrSynthesize`, the one place playback asks for a sentence's
 * file, and only when the session has already been audible — a first sentence is a load,
 * not the TTS-F26 gap.
 *
 * These tests drive the real engine through its injected player and sentence source, so
 * they also stand as the check that reporting changed nothing about how it plays: the
 * sentence indices and the session state asserted here are the same ones the engine's own
 * tests assert without a record attached.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsSynthesisUnderrunTest {

    private fun sentences(count: Int) = (0 until count).map { TtsSentence(it, "p$it", "Sentence $it.") }

    @Test
    fun `the first sentence of a session is a load, not an underrun`() = runTest {
        val directory = Files.createTempDirectory("tts-underrun-first").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), FakeSentenceAudioSource(directory.toOkioPath()),
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            engine.setSentences(sentences(3))
            engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = false)
            runCurrent()

            assertEquals(0, record.count.value, "the start of a session is not a gap")
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `a jump to a sentence that is not ready is not an underrun`() = runTest {
        // RA-3 review: a skip, a seek or Previous/Next lands where nothing was made yet;
        // that wait is the user's jump, not the phone falling behind.
        val directory = Files.createTempDirectory("tts-underrun-jump").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), FakeSentenceAudioSource(directory.toOkioPath()),
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            engine.setSentences(sentences(6))
            engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = false)
            player.reportPlaylistItem()
            player.reportReady()
            player.reportPlaying(true)
            runCurrent()

            engine.playFrom(5, "en-us", 1f, 1f, showPlaybackNotification = false)
            runCurrent()

            assertEquals(0, record.count.value, "a jump's wait counted as falling behind")
            // And playback went where it was asked to go, as it did before.
            assertEquals(5, engine.currentSentenceIndex)
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `a sentence that is not ready during continuous reading is an underrun`() = runTest {
        val directory = Files.createTempDirectory("tts-underrun-gap").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val source = FakeSentenceAudioSource(directory.toOkioPath()).apply { deferredTexts += "Sentence 1." }
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source,
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            startReading(engine, player)
            // Sentence 0 plays out while sentence 1 is still being made.
            player.finishCurrentItem()
            runCurrent()

            assertEquals(1, record.count.value)
            source.completeSynthesis("Sentence 1.")
            runCurrent()
            assertEquals(1, engine.currentSentenceIndex)
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `repeated waits widen the engine lookahead by two sentences`() = runTest {
        val directory = Files.createTempDirectory("tts-lookahead-stall").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val record = TtsSynthesisUnderrunRecord()
        val source = FakeSentenceAudioSource(directory.toOkioPath())
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source,
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(FakeTtsEnginePlayer()), dispatcher, record,
        )
        try {
            engine.setSentences(sentences(10))
            engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = false)
            runCurrent()
            assertTrue("Sentence 4." in source.requestedTexts)
            assertFalse("Sentence 5." in source.requestedTexts)

            repeat(2) { record.sentenceStarted(waitMs = 2_500) }
            engine.playFrom(1, "en-us", 1f, 1f, showPlaybackNotification = false)
            runCurrent()
            assertTrue("Sentence 7." in source.requestedTexts)
            assertFalse("Sentence 8." in source.requestedTexts)
            assertFalse(record.isFallingBehind.value, "the wider buffer gets a chance before offering chapter preparation")
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `a rate change, a voice change and Play after a pause start the falling-behind line afresh`() = runTest {
        val directory = Files.createTempDirectory("tts-underrun-afresh").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), FakeSentenceAudioSource(directory.toOkioPath()),
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        fun fallBehind() {
            repeat(3) { i -> record.noteSentence(waitMs = 5_000, atMs = i * 1_000L) }
            assertTrue(record.isFallingBehind.value)
        }
        try {
            startReading(engine, player)

            fallBehind()
            engine.playFrom(engine.currentSentenceIndex, "en-us", 1.2f, 1f, showPlaybackNotification = false)
            runCurrent()
            assertFalse(record.isFallingBehind.value, "a rate change")

            fallBehind()
            engine.playFrom(engine.currentSentenceIndex, "en-gb", 1.2f, 1f, showPlaybackNotification = false)
            runCurrent()
            assertFalse(record.isFallingBehind.value, "a voice change")

            player.reportPlaylistItem()
            player.reportReady()
            player.reportPlaying(true)
            runCurrent()
            fallBehind()
            engine.pause()
            runCurrent()
            engine.resume()
            runCurrent()
            assertFalse(record.isFallingBehind.value, "Play after a pause")
            assertTrue(record.shouldOfferPreparation.first(), "resuming can show an unanswered offer")
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    private fun TtsSynthesisUnderrunRecord.fallBehind() {
        repeat(3) { i -> noteSentence(waitMs = 5_000, atMs = i * 1_000L) }
        assertTrue(isFallingBehind.value)
    }

    @Test
    fun `Play from the notification after a pause starts the falling-behind line afresh`() = runTest {
        // RA-3 round 2: Play from the notification, lock screen or a headset reaches the
        // engine through the player, not through resume().
        val directory = Files.createTempDirectory("tts-underrun-notification").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), FakeSentenceAudioSource(directory.toOkioPath()),
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            startReading(engine, player)
            record.fallBehind()
            player.reportOutsidePause()
            runCurrent()
            assertTrue(record.isFallingBehind.value, "a pause alone keeps the line")

            player.reportOutsideResume()
            runCurrent()
            assertFalse(record.isFallingBehind.value, "Play from the notification")
            assertTrue(record.shouldOfferPreparation.first(), "resuming can show an unanswered offer")
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `a voice change, Play and a rate change leave the slow-voice count alone`() = runTest {
        // RA-3 round 2: the count is "caught waiting twice in one session"; only the
        // falling-behind window starts afresh at these points.
        val directory = Files.createTempDirectory("tts-underrun-count").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val source = FakeSentenceAudioSource(directory.toOkioPath()).apply { deferredTexts += "Sentence 1." }
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source,
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            startReading(engine, player)
            player.finishCurrentItem()
            runCurrent()
            assertEquals(1, record.count.value)
            source.completeSynthesis("Sentence 1.")
            runCurrent()

            engine.playFrom(engine.currentSentenceIndex, "en-gb", 1.2f, 1f, showPlaybackNotification = false)
            runCurrent()
            assertEquals(1, record.count.value, "a voice and rate change")

            engine.pause()
            runCurrent()
            engine.resume()
            runCurrent()
            assertEquals(1, record.count.value, "Play after a pause")
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    private fun chapterTwo() = (0..1).map { TtsSentence(it, "q$it", "Chapter two $it.") }

    private fun kotlinx.coroutines.test.TestScope.readChapterOneToItsEnd(
        engine: TtsReadAloudEngine,
        player: FakeTtsEnginePlayer,
        showNotification: Boolean = false,
        beforeEnd: () -> Unit = {},
    ) {
        engine.setSentences(sentences(2))
        launch { engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = showNotification) }
        runCurrent()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        runCurrent()
        beforeEnd()
        repeat(2) {
            player.finishCurrentItem()
            runCurrent()
        }
    }

    @Test
    fun `the first sentence of a chapter after a hand-over is not counted`() = runTest {
        // RA-34: the app stops the engine on the page change before the next chapter plays.
        val directory = Files.createTempDirectory("tts-underrun-handover").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val source = FakeSentenceAudioSource(directory.toOkioPath()).apply { deferredTexts += "Chapter two 0." }
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source,
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            readChapterOneToItsEnd(engine, player) { record.fallBehind() }

            engine.stop()
            runCurrent()

            engine.setSentences(chapterTwo())
            launch { engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = false) }
            runCurrent()

            assertEquals(0, record.count.value, "the wait at a chapter's first sentence is not counted")
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `the next chapter needs its own stalls but keeps the wider lookahead`() = runTest {
        val directory = Files.createTempDirectory("tts-underrun-next-offer").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), FakeSentenceAudioSource(directory.toOkioPath()),
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            readChapterOneToItsEnd(engine, player) { record.fallBehind() }
            assertTrue(record.shouldExtendLookahead)
            assertFalse(record.shouldOfferPreparation.first(), "an offer cannot carry into the next chapter")
            repeat(2) { i -> record.noteSentence(waitMs = 5_000, atMs = 3_000L + i * 1_000L) }
            assertFalse(record.shouldOfferPreparation.first())
            record.noteSentence(waitMs = 5_000, atMs = 5_000L)
            assertTrue(record.shouldOfferPreparation.first())
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `a chapter skip preserves the answer until a real stop`() = runTest {
        val directory = Files.createTempDirectory("tts-underrun-skip-offer").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), FakeSentenceAudioSource(directory.toOkioPath()),
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            startReading(engine, player)
            record.fallBehind()
            assertTrue(record.answerPreparationOffer())
            engine.stop(keepPreparationOfferAnswer = true)
            engine.stop(keepPreparationOfferAnswer = true) // the locator change follows the transport tap
            startReading(engine, player)
            record.fallBehind()
            assertFalse(record.shouldOfferPreparation.first())

            engine.stop()
            startReading(engine, player)
            record.fallBehind()
            assertTrue(record.shouldOfferPreparation.first())
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `opening another book during handover ends the old offer session`() = runTest {
        val directory = Files.createTempDirectory("tts-underrun-book-switch").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val mediaSession = FakeReadAloudMediaSession()
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), FakeSentenceAudioSource(directory.toOkioPath()),
            mediaSession, FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        fun reopenHandover() {
            engine.setPlaybackInfo(TtsPlaybackInfo("local", "first", BookType.EBOOK, "Book", "Chapter", null, "one.xhtml"))
            readChapterOneToItsEnd(engine, player, showNotification = true) {
                record.fallBehind()
                assertTrue(record.answerPreparationOffer())
            }
            assertTrue(engine.isBetweenChapters)
            engine.endChapterGap()
            engine.reopenHandOver()
            assertFalse(engine.isBetweenChapters)
            assertTrue(engine.isHandingOver)
        }
        try {
            reopenHandover()
            val mediaStops = mediaSession.stops
            engine.stopIfPlayingAnotherBook("other")
            assertEquals(mediaStops + 1, mediaSession.stops, "the old book must also stop on the media controls")
            assertFalse(engine.isHandingOver)
            startReading(engine, player)
            record.fallBehind()
            assertTrue(record.shouldOfferPreparation.first())
            engine.stop()

            reopenHandover()
            player.setItems(listOf(TtsEnginePlayerItem(
                mediaId = "audiobook:1",
                file = directory.toOkioPath() / "audiobook.m4a",
                title = "Audiobook",
                artist = "",
                displayTitle = "Audiobook",
                artworkData = null,
            )))
            player.reportPlaylistItem()
            val stopsBeforeSwitch = mediaSession.stops
            engine.stopIfPlayingAnotherBook("other")
            assertFalse(engine.isHandingOver)
            assertEquals(stopsBeforeSwitch, mediaSession.stops, "the audiobook now owns the player")
            assertEquals("audiobook:1", player.currentMediaId)
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `a chapter the user picked after the end does not count`() = runTest {
        val directory = Files.createTempDirectory("tts-underrun-picked").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val source = FakeSentenceAudioSource(directory.toOkioPath()).apply { deferredTexts += "Chapter two 0." }
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source,
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            readChapterOneToItsEnd(engine, player)
            engine.stop()
            runCurrent()

            engine.setSentences(chapterTwo())
            launch { engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = false) }
            runCurrent()

            assertEquals(0, record.count.value, "a picked chapter is a jump")
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    private fun kotlinx.coroutines.test.TestScope.startReading(engine: TtsReadAloudEngine, player: FakeTtsEnginePlayer) {
        engine.setSentences(sentences(6))
        launch { engine.playFrom(0, "en-us", 1f, 1f, showPlaybackNotification = false) }
        runCurrent()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        runCurrent()
    }

    @Test
    fun `ending the session starts the count again, so "one session" means one`() = runTest {
        val directory = Files.createTempDirectory("tts-underrun-reset").toFile()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val record = TtsSynthesisUnderrunRecord()
        val source = FakeSentenceAudioSource(directory.toOkioPath()).apply { deferredTexts += "Sentence 1." }
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source,
            FakeReadAloudMediaSession(), FakeTtsEnginePlayerProvider(player), dispatcher, record,
        )
        try {
            startReading(engine, player)
            player.finishCurrentItem()
            runCurrent()
            assertEquals(1, record.count.value)

            engine.stop()
            runCurrent()

            assertEquals(0, record.count.value)
        } finally {
            engine.close()
            Dispatchers.resetMain()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `two waits in one session are what design decision 3 asks for`() = runTest {
        // The threshold itself is the pure preparedChapterSlowVoice; this pins that the
        // record really can reach it from real playback.
        val record = TtsSynthesisUnderrunRecord()
        record.recordWait()
        assertEquals(false, preparedChapterSlowVoice(TtsPreparationSpeedRecord(), "v", record.count.value))
        record.recordWait()
        assertEquals(true, preparedChapterSlowVoice(TtsPreparationSpeedRecord(), "v", record.count.value))
    }
}
