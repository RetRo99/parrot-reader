package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.cast.SpokenPiece
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path

/**
 * long-sentence-parts-phones (QA-BUG-3014, QA-BUG-3011): a live neural sentence over 150 characters is made in parts of 50 to 100
 * characters, as the web app does. The player queues one item per part under the sentence's own media id, so the sentence stays the
 * unit: one "finished" per sentence, after its last part.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsReadAloudEnginePartsTest {
    private val directory: Path = createTestDirectory("tts-engine-parts")
    private val player = FakeTtsEnginePlayer()
    private val audioSource = FakeSentenceAudioSource(directory)
    private val mediaSession = FakeReadAloudMediaSession()
    private val uncaught = mutableListOf<Throwable>()
    private var engine: TtsReadAloudEngine? = null
    private val finished = mutableListOf<Int>()

    private val info = TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml", isLastChapter = true)
    private val parts = TtsSentenceChunker.parts(LONG)
    private val shorts = listOf(TtsSentence(1, "p1", "Short one."), TtsSentence(2, "p2", "Short two."))

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    @AfterTest fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    /** The speech length of each text: 60 ms a character, so part lengths add up to about the whole. */
    private fun speak(vararg texts: String) = texts.forEach { audioSource.durationsByText[it] = it.length * 60L }

    private fun TestScope.start(sentences: List<TtsSentence>, from: Int = 0, voice: String = NEURAL, notification: Boolean = false): TtsReadAloudEngine {
        speak(*sentences.map { it.text }.toTypedArray(), *parts.toTypedArray())
        val created = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(), audioGenerator = audioSource, mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, error -> uncaught += error },
        ).also { engine = it }
        created.clockMs = { testScheduler.currentTime }
        created.setPlaybackInfo(info)
        created.setSentences(sentences)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { created.finishedSentences.collect { finished += it.index } }
        launch { created.playFrom(from, voice, 1f, 1f, completeChapterOnEnd = true, showPlaybackNotification = notification) }
        return created
    }

    private val seenAtMs = mutableMapOf<String, Long>()

    /** Runs in 50 ms steps of virtual time and notes when each player command first appeared. */
    private fun TestScope.runSteps(steps: Int = 400) {
        repeat(steps) {
            runCurrent()
            player.commands.forEach { seenAtMs.getOrPut(it) { testScheduler.currentTime } }
            testScheduler.advanceTimeBy(50)
        }
        runCurrent()
        player.commands.forEach { seenAtMs.getOrPut(it) { testScheduler.currentTime } }
    }

    private fun startedPlaying() {
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
    }

    private fun queued(index: Int) = player.queuedItems.count { it.mediaId == "tts:book-1:$index" }

    private fun madeInParts() {
        assertTrue(parts.size >= 2, "the test sentence is cut: $parts")
        assertEquals(parts[0], audioSource.requestedTexts.firstOrNull(), "the sentence was made whole, not in parts (first request ${audioSource.requestedTexts.firstOrNull()?.take(30)})")
    }

    @Test
    fun `a long first sentence on a slow voice starts with its first part and finishes once after its last part`() = runTest {
        audioSource.workPerSpeech = 0.6
        start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        runSteps()
        madeInParts()
        val firstItems = seenAtMs.entries.first { it.key.startsWith("setItems") }
        assertTrue(firstItems.value <= 5_000L, "the player got its first item at ${firstItems.value} ms (a whole sentence of ${LONG.length * 60} ms speech takes ${(LONG.length * 60 * 0.6).toLong() + 115} ms)")
        assertEquals(parts.size, queued(0), "one item per part")
        val ofSentence = player.queuedItems.filter { it.mediaId == "tts:book-1:0" }
        assertEquals(listOf(0L) + List(parts.size - 1) { 55_000L }, ofSentence.map { it.clipStartUs }, "only a later part skips the head quiet")
        startedPlaying()
        repeat(parts.size - 1) { player.finishCurrentItem() }
        assertEquals(emptyList(), finished, "a part ending was told as a finished sentence")
        player.finishCurrentItem()
        runCurrent()
        assertEquals(listOf(0), finished, "the sentence finished once, after its last part")
        assertEquals("tts:book-1:1", player.currentMediaId, "the next sentence follows the last part")
    }

    @Test
    fun `part 1 ends before part 2 is made so no finished and no advance and playback goes on when part 2 arrives`() = runTest {
        audioSource.deferredTexts += parts[1]
        start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        player.finishCurrentItem()
        advanceUntilIdle()
        assertEquals(emptyList(), finished, "sentence 0 was told finished when part 1 of ${parts.size} ended")
        assertTrue(player.commands.none { it == "setItems:tts:book-1:1" }, "the next sentence started while part 2 was not made: ${player.commands}")
        audioSource.completeSynthesis(parts[1])
        advanceUntilIdle()
        assertEquals(parts.size, queued(0), "every part reached the player once: ${player.commands}")
        assertTrue(player.commands.lastIndexOf("play") > player.commands.lastIndexOf("setItems:tts:book-1:0"), "playback went on with part 2: ${player.commands}")
        assertTrue(player.commands.none { it == "play-ignored-ended" }, "the late part met an ended player: ${player.commands}")
        assertEquals(emptyList(), finished, "still no finished before the last part has played")
    }

    @Test
    fun `pause and resume inside part 2 neither finish the sentence nor queue a part again`() = runTest {
        val engine = start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        player.finishCurrentItem()
        engine.pause()
        engine.resume()
        advanceUntilIdle()
        assertEquals(emptyList(), finished, "a pause inside a part finished the sentence")
        assertEquals(parts.size, queued(0), "a part was queued twice")
    }

    @Test
    fun `a seek inside a sentence made in parts starts it again from its first part and skips no word`() = runTest {
        start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        player.finishCurrentItem()
        val setItemsBefore = player.commands.count { it.startsWith("setItems:tts:book-1:0") }
        mediaSession.requestChapterPosition(1_000L)
        advanceUntilIdle()
        assertTrue(player.commands.none { it.startsWith("seekTo") }, "a seek inside one part of a sentence: ${player.commands}")
        assertEquals(setItemsBefore + 1, player.commands.count { it.startsWith("setItems:tts:book-1:0") }, "the sentence did not start again: ${player.commands}")
        assertEquals(parts.size, player.items.count { it.mediaId == "tts:book-1:0" }, "every part plays again, from the first")
        assertEquals("tts:book-1:0", player.currentMediaId, "a later sentence played after a seek inside sentence 0")
        assertEquals(emptyList(), finished)
    }

    @Test
    fun `a first sentence served from the cache does not make the voice fast so the next long sentence is cut`() = runTest {
        audioSource.workPerSpeech = 0.6
        audioSource.cachedTexts += "Short one."
        start(listOf(TtsSentence(0, "p0", "Short one."), TtsSentence(1, "p1", LONG)))
        runSteps()
        assertTrue(audioSource.requestedTexts.contains(parts[0]), "the long sentence was made whole after a cached one: ${audioSource.requestedTexts.map { it.take(20) }}")
    }

    /** What the lock screen shows for [position] ms inside [item] of sentence [index] (the arithmetic the Android and iPhone sessions both use). */
    private fun shown(index: Int, item: TtsEnginePlayerItem, position: Long, itemDurationMs: Long) =
        mediaSession.lastTimeline!!.chapterPositionMs(index, position, itemDurationMs, item.partStartMs, 1f)

    private fun TestScope.partsOfFirstSentence(): List<TtsEnginePlayerItem> {
        start(listOf(TtsSentence(0, "p0", LONG)) + shorts, notification = true)
        runSteps()
        madeInParts()
        return player.queuedItems.filter { it.mediaId == "tts:book-1:0" }
    }

    @Test
    fun `the lock-screen position does not go back at a part cut or at the end of the sentence`() = runTest {
        val items = partsOfFirstSentence()
        val lengths = parts.map { it.length * 60L }
        for (k in 0 until items.lastIndex) {
            val endOfPart = shown(0, items[k], lengths[k], lengths[k])
            val startOfNext = shown(0, items[k + 1], 0L, lengths[k + 1])
            assertTrue(startOfNext >= endOfPart, "part $k to ${k + 1}: the position went from $endOfPart to $startOfNext")
        }
        val endOfSentence = shown(0, items.last(), lengths.last(), lengths.last())
        assertTrue(mediaSession.lastTimeline!!.chapterPositionMs(1, 0L, 1_000L) >= endOfSentence, "the next sentence starts before the last part ends")
    }

    @Test
    fun `the lock-screen position is the same after a Pause and a Play`() = runTest {
        val items = partsOfFirstSentence()
        startedPlaying()
        val before = shown(0, items[0], 1_000L, parts[0].length * 60L)
        engine!!.pause()
        engine!!.resume()
        runSteps(20)
        assertEquals(before, shown(0, items[0], 1_000L, parts[0].length * 60L), "Pause and Play moved the position")
    }

    @Test
    fun `a part with no duration is counted at its estimate and not at 0 ms so the next part starts after it`() = runTest {
        audioSource.nullDurationTexts += parts[1]
        val items = partsOfFirstSentence()
        assertTrue(items[2].partStartMs!! > items[1].partStartMs!!, "part 2 starts at ${items[2].partStartMs} ms of speech, part 1 at ${items[1].partStartMs}: the part with no duration counted as 0 ms")
    }

    @Test
    fun `a first part with no duration still lets the part after it skip the voice's head quiet`() = runTest {
        audioSource.nullDurationTexts += parts[0]
        val items = partsOfFirstSentence()
        assertTrue(items[1].partStartMs!! > 0L, "part 1 starts at ${items[1].partStartMs} ms of speech")
        assertEquals(55_000L, items[1].clipStartUs, "part 1 did not skip the head quiet")
    }

    private fun TestScope.collectFailures(): List<TtsReadAloudEngine.PlaybackFailure> {
        val collected = mutableListOf<TtsReadAloudEngine.PlaybackFailure>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine!!.playbackFailures.collect { collected += it } }
        return collected
    }

    @Test
    fun `Play after a Pause in part 1 plays on and part 2 is queued once and the sentence finishes once`() = runTest {
        audioSource.deferredTexts += parts[1]
        val engine = start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        engine.pause()
        val playsBefore = player.commands.count { it == "play" }
        engine.resume()
        advanceUntilIdle()
        assertEquals(playsBefore + 1, player.commands.count { it == "play" }, "Play after Pause did not reach the player: ${player.commands}")
        audioSource.completeSynthesis(parts[1])
        advanceUntilIdle()
        assertEquals(parts.size, queued(0), "a part was queued twice or never")
        repeat(parts.size) { player.finishCurrentItem() }
        advanceUntilIdle()
        assertEquals(listOf(0), finished)
    }

    @Test
    fun `a word tap while part 1 plays does not let go of the rest of the sentence`() = runTest {
        audioSource.deferredTexts += parts[1]
        val engine = start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        engine.holdPrefetchForWord()
        engine.resumePrefetchAfterWord()
        audioSource.completeSynthesis(parts[1])
        advanceUntilIdle()
        assertEquals(parts.size, queued(0), "the parts of the playing sentence were dropped by the word tap: ${player.commands}")
        repeat(parts.size) { player.finishCurrentItem() }
        advanceUntilIdle()
        assertEquals(listOf(0), finished)
    }

    private fun TestScope.partFailsWhileWaiting(mode: String) {
        audioSource.deferredTexts += parts[1]
        when (mode) {
            "error" -> audioSource.failingTexts += parts[1]
            "cancelled" -> audioSource.cancelledTexts += parts[1]
            else -> audioSource.throwingTexts += parts[1]
        }
        val failures = collectFailures()
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        player.finishCurrentItem()
        advanceUntilIdle()
        audioSource.completeSynthesis(parts[1])
        advanceUntilIdle()
        assertEquals(emptyList(), uncaught.map { it.toString() }, "an exception escaped the engine")
        assertEquals(1, failures.size, "the failed part was not reported once: $failures")
        assertEquals(false, engine!!.isPlaying.value, "the session was left playing")
        assertEquals(1, queued(0), "a part was queued after it failed")
    }

    @Test
    fun `part 2 gets no audio while the queue waits for it so the failure is reported`() = runTest {
        start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        partFailsWhileWaiting("error")
    }

    @Test
    fun `part 2 is cancelled while the queue waits for it so the failure is reported`() = runTest {
        start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        partFailsWhileWaiting("cancelled")
    }

    @Test
    fun `part 2 throws while the queue waits for it so the failure is reported`() = runTest {
        start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        partFailsWhileWaiting("thrown")
    }

    @Test
    fun `a long sentence whose whole audio is cached is not cut again`() = runTest {
        audioSource.workPerSpeech = 0.6
        audioSource.cachedTexts += LONG
        start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        runSteps()
        assertEquals(LONG, audioSource.requestedTexts.firstOrNull(), "a cached whole sentence was cut: ${audioSource.requestedTexts.map { it.take(20) }}")
    }

    @Test
    fun `a first live reading of 1 or more with every later sentence cached still starts when the cached piece is there`() = runTest {
        audioSource.workPerSpeech = 1.2
        audioSource.cachedTexts += shorts.map { it.text }
        start(listOf(TtsSentence(0, "p0", "Short zero.")) + shorts)
        runSteps()
        val first = seenAtMs.entries.firstOrNull { it.key.startsWith("setItems") }
        assertTrue(first != null && first.value <= 3_000L, "first sound at ${first?.value} ms")
    }

    @Test
    fun `Next during part 1 queues and plays no later part of that sentence`() = runTest {
        audioSource.deferredTexts += parts[1]
        val engine = start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        engine.skipToNextSentence()
        advanceUntilIdle()
        audioSource.completeSynthesis(parts[1])
        advanceUntilIdle()
        assertEquals(1, queued(0), "a later part of the skipped sentence was queued")
        assertEquals("tts:book-1:1", player.currentMediaId)
    }

    @Test
    fun `Stop during part 1 leaves the later parts unmade and unqueued`() = runTest {
        audioSource.deferredTexts += parts[1]
        val engine = start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        engine.stop()
        advanceUntilIdle()
        audioSource.completeSynthesis(parts[1])
        advanceUntilIdle()
        assertEquals(1, queued(0), "a part was queued after Stop")
        assertEquals(emptyList(), finished)
    }

    @Test
    fun `Previous back onto a sentence made in parts plays all its parts again`() = runTest {
        val engine = start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        repeat(parts.size) { player.finishCurrentItem() }
        advanceUntilIdle()
        engine.skipToPreviousSentence()
        advanceUntilIdle()
        assertEquals(parts.size, player.items.count { it.mediaId == "tts:book-1:0" }, "the playlist after Previous: ${player.items.map { it.mediaId }}")
    }

    @Test
    fun `a prepared sentence of 220 characters stays one item and is never synthesized`() = runTest {
        val prepared = PreparedSentenceAudioSource(directory)
        val saved = PreparedVoiceSettings("kokoro:heart", null, 1f, 1f)
        val chapter = TtsPlaybackInfo("server", "book", BookType.EBOOK, "Book", "Chapter", null, "chapter.xhtml")
        prepared.install("book", "server", "chapter.xhtml", listOf(LONG), saved, listOf(12_000L))
        val created = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(), audioGenerator = prepared, mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, error -> uncaught += error },
        ).also { engine = it }
        created.setPlaybackInfo(chapter)
        created.setSentences(listOf(TtsSentence(0, "p0", LONG)))
        launch { created.playFrom(0, NEURAL, 1f, 1f, showPlaybackNotification = false) }
        advanceUntilIdle()
        assertEquals(0, prepared.synthesisCalls, "a prepared sentence was made live")
        assertEquals(1, player.items.size, "a prepared sentence was cut: ${player.items.map { it.mediaId }}")
    }

    @Test
    fun `a cast sentence is never cut`() = runTest {
        val created = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(), audioGenerator = audioSource, mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, error -> uncaught += error },
        ).also { this@TtsReadAloudEnginePartsTest.engine = it }
        created.castSource = { _, _, _ -> listOf(listOf(SpokenPiece(LONG, "kokoro:anne"), SpokenPiece("said Anne.", NEURAL)), null, null) }
        created.setPlaybackInfo(info)
        created.setSentences(listOf(TtsSentence(0, "p0", "$LONG said Anne.")) + shorts)
        launch { created.playFrom(0, NEURAL, 1f, 1f, showPlaybackNotification = false) }
        advanceUntilIdle()
        assertEquals(1, audioSource.requestedTexts.count { it == LONG }, "a cast piece was cut: ${audioSource.requestedTexts.map { it.take(20) }}")
    }

    @Test
    fun `translated listening never cuts the sentence it falls back to`() = runTest {
        val translation = FakeTranslationAudio(directory).also { it.none += 0 }
        val created = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(), audioGenerator = audioSource, mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, error -> uncaught += error },
        ).also { engine = it }
        created.translationAudio = translation
        created.translationOnly = true
        created.setPlaybackInfo(info)
        created.setSentences(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        launch { created.playFrom(0, NEURAL, 1f, 1f, showPlaybackNotification = false) }
        advanceUntilIdle()
        assertEquals(listOf(LONG), audioSource.requestedTexts.filter { it.length > 100 }, "the original read as it is was cut")
    }

    @Test
    fun `a voice seen fast is cut for its first sentence only and never after`() = runTest {
        speak(LONG2)
        audioSource.workPerSpeech = 0.01
        audioSource.durationsByText["Short one."] = 20_000L
        start(listOf(TtsSentence(0, "p0", LONG), TtsSentence(1, "p1", LONG2)))
        runSteps(100)
        madeInParts() // nothing is known of a voice on its first long sentence
        assertEquals(1, audioSource.requestedTexts.count { it == LONG2 }, "a voice seen fast was cut again: ${audioSource.requestedTexts.map { it.take(20) }}")
    }

    @Test
    fun `a sentence made in parts is not saved as live audio`() = runTest {
        val saved = mutableListOf<TtsPreparedLiveAudioSave>()
        val engine = start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        engine.onLiveAudioFinished = { saved += it }
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        repeat(parts.size) { player.finishCurrentItem() }
        advanceUntilIdle()
        assertTrue(saved.none { it.sentenceIndex == 0 }, "a part-made sentence was saved as whole-sentence audio")
    }

    @Test
    fun `the duration of a sentence made in parts is the sum of its parts once made and never below what is made`() = runTest {
        val shown = mutableListOf<Long>()
        val engine = start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.currentSentenceDurationMs.collect { shown += it } }
        advanceUntilIdle()
        madeInParts()
        startedPlaying()
        advanceUntilIdle()
        assertEquals(parts.sumOf { it.length * 60L }, engine.currentSentenceDurationMs.value, "the duration shown once every part is made: $shown")
        val shownFrom = shown.dropWhile { it == 0L }
        assertTrue(shownFrom.zipWithNext().all { (a, b) -> b >= parts.first().length * 60L || a == 0L }, "the duration fell below the first part: $shown")
    }

    @Test
    fun `a 19 second first sentence at 0 point 55 does not wait for the whole sentence`() = runTest {
        val text = (LONG + " " + LONG2).take(300)
        val nineteen = TtsSentenceChunker.parts(text)
        assertTrue(nineteen.size >= 3, "three parts or more: ${nineteen.size}")
        nineteen.forEach { audioSource.durationsByText[it] = (18_900L * it.length / text.length) }
        audioSource.durationsByText[text] = 18_900L
        audioSource.workPerSpeech = 0.55
        val created = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(), audioGenerator = audioSource, mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, error -> uncaught += error },
        ).also { engine = it }
        created.clockMs = { testScheduler.currentTime }
        created.setPlaybackInfo(info)
        created.setSentences(listOf(TtsSentence(0, "p0", text)) + shorts)
        launch { created.playFrom(0, NEURAL, 1f, 1f, showPlaybackNotification = false) }
        runSteps()
        assertEquals(nineteen[0], audioSource.requestedTexts.firstOrNull(), "the first request was the whole sentence")
        val playAt = seenAtMs.getValue("play")
        assertTrue(playAt <= 5_000L, "first sound at $playAt ms: the whole sentence takes ${(18_900 * 0.55).toLong()} ms to make")
    }

    @Test
    fun `the next sentence is made after every part of the playing sentence`() = runTest {
        audioSource.workPerSpeech = 0.6
        start(listOf(TtsSentence(0, "p0", LONG)) + shorts)
        runSteps()
        madeInParts()
        assertEquals(parts + shorts[0].text, audioSource.requestedTexts.take(parts.size + 1), "synthesis order: every part of sentence 0, then sentence 1")
    }

    private val lastLong = listOf(TtsSentence(0, "p0", "Short one."), TtsSentence(1, "p1", "Short two."), TtsSentence(2, "p2", LONG))

    /** A chapter that ends on a long sentence on a slow voice, with the next chapter's opening to make; sentences 0 and 1 are heard. */
    private fun TestScope.playToLastSentence(afterStart: (TtsReadAloudEngine) -> Unit = {}) {
        audioSource.workPerSpeech = 0.6
        val created = start(lastLong)
        created.setPlaybackInfo(info.copy(isLastChapter = false))
        created.nextChapterOpening = { _, _ -> listOf("Next one.", "Next two.") }
        audioSource.durationsByText["Next one."] = 10_000L
        audioSource.durationsByText["Next two."] = 1_000L
        runSteps(100)
        startedPlaying()
        afterStart(created)
        repeat(2) { player.finishCurrentItem(); runSteps(40) }
        runSteps(300)
    }

    private fun assertPartsThenNextChapter(nextIsMade: Boolean = true) {
        assertTrue(parts.size >= 3, "the test sentence is cut: $parts")
        val requested = audioSource.requestedTexts
        assertTrue(parts.all { it in requested }, "every part of the last sentence was made: $requested")
        assertTrue(!nextIsMade || "Next one." in requested, "the next chapter's opening was made: $requested")
        assertTrue("Next one." !in requested || requested.indexOf("Next one.") > requested.indexOf(parts.last()), "synthesis order: the parts first, then the next chapter: ${requested.map { it.take(12) }}")
    }

    @Test
    fun `the next chapter's opening is made after every part of the last sentence`() = runTest {
        playToLastSentence()
        assertPartsThenNextChapter()
    }

    @Test
    fun `a word hold two sentences earlier that is never lifted does not let the next chapter in between the parts`() = runTest {
        playToLastSentence { it.holdPrefetchForWord() }
        assertPartsThenNextChapter(nextIsMade = false) // held, the opening waits (it is made at the hand-over)
    }

    @Test
    fun `the next chapter's opening waits while a sentence ahead of the playing one is not made`() = runTest {
        val sentences = listOf(TtsSentence(0, "p0", "Short one."), TtsSentence(1, "p1", "Short two."), TtsSentence(2, "p2", "Short three."))
        audioSource.failingTexts += "Short three."
        val created = start(sentences)
        created.setPlaybackInfo(info.copy(isLastChapter = false))
        created.nextChapterOpening = { _, _ -> listOf("Next one.") }
        runSteps(100)
        startedPlaying()
        runSteps(300)
        assertTrue("Next one." !in audioSource.requestedTexts, "the opening came before a sentence ahead was made: ${audioSource.requestedTexts}")
    }

    private companion object {
        const val NEURAL = "kokoro:af_heart"
        const val LONG = "The old keeper walked slowly along the cliff, past the lamp and the rope, and down to the harbour where the boats lay, tied by the stern; he counted them twice, then once more, and still found one gone."
        const val LONG2 = "Nobody on the quay could say where the missing boat had gone, and the tide was already turning, so the keeper lit the lamp early, rang the bell twice, and waited."
    }
}
