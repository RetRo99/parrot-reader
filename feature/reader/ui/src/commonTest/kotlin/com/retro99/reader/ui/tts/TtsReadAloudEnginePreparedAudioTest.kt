package com.retro99.reader.ui.tts

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import okio.Path

import com.retro99.books.domain.model.BookType
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.pronunciation.PronunciationLexicon
import com.retro99.reader.domain.pronunciation.PronunciationRule
import com.retro99.reader.domain.pronunciation.PronunciationScope
import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import okio.FileNotFoundException
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class TtsReadAloudEnginePreparedAudioTest {

    private val directory: Path = createTestDirectory("tts-prepared-playback")
    private val player = FakeTtsEnginePlayer()
    private val source = PreparedSentenceAudioSource(directory)
    private val errors = mutableListOf<Throwable>()
    private var engine: TtsReadAloudEngine? = null

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    @Test
    fun `saved 1 point 0 current 1 point 5 plays the complete other voice with speed 1 point 5`() = runTest {
        val text = "A prepared sentence."
        val saved = PreparedVoiceSettings("kokoro:heart", null, 1f, 1f)
        source.install(bookId, serverId, href, listOf(text), saved, listOf(10_000L))
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence(text)))

        play(engine, voiceId = "en-us", rate = 1.5f, pitch = 1.2f)
        startedPlaying()

        assertEquals(0, source.synthesisCalls)
        assertEquals(1, source.preparedLookups)
        assertEquals(1.5f, player.speed)
        assertEquals(1.2f, player.pitch)
        assertEquals(6_666L, engine.currentSentenceDurationMs.value)
        assertEquals("kokoro:heart", engine.playingPreparedVoiceId.value)
    }

    @Test
    fun `live start applies pronunciation only to sentences it will synthesize`() = runTest {
        val spoken = mutableListOf<String>()
        val originalWriters = Logger.config.logWriterList
        val originalSeverity = Logger.config.minSeverity
        val originalTrace = TtsTrace.enabled
        val originalLexicon = SpokenTexts.testing
        val writer = object : LogWriter() {
            override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
                if (tag == TtsTrace.TAG) {
                    TtsTrace.parse(message)?.takeIf { it.second == "spoken" }?.third?.get("text")?.let(spoken::add)
                }
            }
        }
        Logger.addLogWriter(writer)
        Logger.setMinSeverity(Severity.Info)
        TtsTrace.enabled = true
        SpokenTexts.testing = PronunciationLexicon(InMemoryPreferences()).also {
            it.save(bookId, PronunciationRule("Quay", "Key"), PronunciationScope.Book)
        }
        try {
            val engine = createEngine()
            engine.setPlaybackInfo(playbackInfo())
            engine.setSentences(List(24) { index -> sentence("Quay is visible from deck $index.", index) })

            play(engine, voiceId = "supertonic:9", rate = 1f, pitch = 1f)

            assertEquals("Key is visible from deck 0.", source.synthesizedTexts.first())
            assertTrue("Key_is_visible_from_deck_0." in spoken)
            assertFalse("Key_is_visible_from_deck_23." in spoken, "a chapter with no prepared audio leaves distant sentences untouched")
        } finally {
            SpokenTexts.testing = originalLexicon
            TtsTrace.enabled = originalTrace
            Logger.setLogWriters(originalWriters)
            Logger.setMinSeverity(originalSeverity)
        }
    }

    @Test
    fun `RA-15 - a chapter split differently since preparing plays the matching sentences prepared and the changed one live`() = runTest {
        val saved = PreparedVoiceSettings("kokoro:heart", null, 1f, 1f)
        source.install(bookId, serverId, href, listOf("Kept sentence.", "Changed sentence."), saved, listOf(10_000L, 8_000L))
        source.forgetPrepared(index = 1)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence("Kept sentence."), sentence("Changed, sentence.", index = 1)))

        // The voice it was prepared in, at another rate.
        play(engine, voiceId = "kokoro:heart", rate = 1.5f, pitch = 1f)
        startedPlaying()
        advanceUntilIdle()

        assertTrue(source.preparedLookups > 0, "the first sentence plays its prepared audio")
        assertEquals(listOf("Changed, sentence."), source.synthesizedTexts, "only the changed sentence is made live")
        assertEquals(PreparedReadLive(sentences = 1, of = 2), engine.preparedReadLive.value, "and the sheet is told")
    }

    @Test
    fun `RA-15 review - a live sentence after a prepared one plays at its own speed - not the prepared clip's`() = runTest {
        val saved = PreparedVoiceSettings("kokoro:heart", null, 1f, 1f)
        source.install(bookId, serverId, href, listOf("Kept sentence.", "Changed sentence."), saved, listOf(10_000L, 8_000L))
        source.forgetPrepared(index = 1)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence("Kept sentence."), sentence("Changed, sentence.", index = 1)))

        play(engine, voiceId = "kokoro:heart", rate = 1.5f, pitch = 1f)
        startedPlaying()
        advanceUntilIdle()

        assertEquals(1.5f, player.speed, "the prepared clip is played 1.5x")
        assertEquals(listOf("tts:book:0"), player.items.map { item -> item.mediaId }, "the live sentence is not queued behind it")

        player.finishCurrentItem()
        advanceUntilIdle()

        assertEquals(listOf("tts:book:1"), player.items.map { item -> item.mediaId })
        assertEquals(1f, player.speed, "the live sentence was made at 1.5x already")
    }

    @Test
    fun `RA-15 review - in another voice a changed sentence reads the whole chapter live - and says so`() = runTest {
        val saved = PreparedVoiceSettings("kokoro:heart", null, 1f, 1f)
        source.install(bookId, serverId, href, listOf("Kept sentence.", "Changed sentence."), saved, listOf(10_000L, 8_000L))
        source.forgetPrepared(index = 1)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence("Kept sentence."), sentence("Changed, sentence.", index = 1)))

        play(engine, voiceId = "en-us", rate = 1f, pitch = 1f)
        startedPlaying()
        advanceUntilIdle()

        assertEquals(0, source.preparedLookups, "no sentence in the prepared voice")
        assertNull(engine.playingPreparedVoiceId.value)
        assertEquals(setOf("Kept sentence.", "Changed, sentence."), source.synthesizedTexts.toSet())
        assertEquals(PreparedReadLive(sentences = 2, of = 2), engine.preparedReadLive.value)
    }

    @Test
    fun `RA-15 review - a chapter whose every sentence changed is read live - and says so`() = runTest {
        val saved = PreparedVoiceSettings("kokoro:heart", null, 1f, 1f)
        source.install(bookId, serverId, href, listOf("Old one.", "Old two."), saved, listOf(10_000L, 8_000L))
        source.forgetPrepared(index = 0)
        source.forgetPrepared(index = 1)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence("New one."), sentence("New two.", index = 1)))

        play(engine, voiceId = "kokoro:heart", rate = 1.5f, pitch = 1f)
        startedPlaying()
        advanceUntilIdle()

        assertEquals(1f, player.speed, "read live, not as a prepared chapter")
        assertEquals(PreparedReadLive(sentences = 2, of = 2), engine.preparedReadLive.value)
    }

    @Test
    fun `F5d C - Stop clears the read-live notice`() = runTest {
        val saved = PreparedVoiceSettings("kokoro:heart", null, 1f, 1f)
        source.install(bookId, serverId, href, listOf("Kept sentence.", "Changed sentence."), saved, listOf(10_000L, 8_000L))
        source.forgetPrepared(index = 1)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence("Kept sentence."), sentence("Changed, sentence.", index = 1)))
        play(engine, voiceId = "kokoro:heart", rate = 1f, pitch = 1f)
        startedPlaying()
        advanceUntilIdle()
        assertEquals(PreparedReadLive(sentences = 1, of = 2), engine.preparedReadLive.value)

        engine.stop()
        advanceUntilIdle()

        assertNull(engine.preparedReadLive.value, "the sheet must not keep the old notice after Stop")
    }

    @Test
    fun `RA-25 review - a prepared file's recorded priming is skipped and taken off its length`() = runTest {
        val text = "A prepared sentence."
        source.install(bookId, serverId, href, listOf(text), PreparedVoiceSettings("kokoro:heart", null, 1f, 1f), listOf(10_000L))
        source.primingUs = 85_333L
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence(text)))

        play(engine, voiceId = "kokoro:heart", rate = 1.5f, pitch = 1f)
        startedPlaying()

        assertEquals(85_333L, player.items.single().clipStartUs)
    }

    @Test
    fun `saved 1 point 2 current 1 point 0 system chapter scales speed and baked pitch`() = runTest {
        val text = "System prepared sentence."
        val saved = PreparedVoiceSettings(null, null, 1.2f, 1.2f)
        source.install(bookId, serverId, href, listOf(text), saved, listOf(10_000L))
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence(text)))

        play(engine, voiceId = "kokoro:heart", rate = 1f, pitch = 1f)
        startedPlaying()

        assertEquals(1f / 1.2f, player.speed)
        assertEquals(1f / 1.2f, player.pitch)
        assertEquals(12_000L, engine.currentSentenceDurationMs.value)
    }

    @Test
    fun `read live note selects synthesis instead of the saved chapter`() = runTest {
        val text = "Read this live."
        source.install(
            bookId, serverId, href, listOf(text),
            PreparedVoiceSettings("kokoro:heart", null, 1f, 1f), listOf(2_000L), readLive = true,
        )
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence(text)))

        play(engine, voiceId = "en-us", rate = 1f, pitch = 1f)
        startedPlaying()

        assertEquals(1, source.synthesisCalls)
        assertEquals(0, source.preparedLookups)
        assertNull(engine.playingPreparedVoiceId.value)
        assertEquals(1f, player.speed)
    }

    @Test
    fun `a missing prepared sentence falls back to live without stopping the chapter`() = runTest {
        val texts = listOf("Prepared one.", "Missing two.")
        source.install(
            bookId, serverId, href, texts,
            PreparedVoiceSettings("kokoro:heart", null, 1f, 1f), listOf(1_000L, 1_500L),
            missingIndices = setOf(1),
        )
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(texts.mapIndexed { index, text -> sentence(text, index) })

        play(engine, voiceId = "en-us", rate = 1f, pitch = 1f)
        advanceUntilIdle()
        startedPlaying()

        assertEquals(listOf("Missing two."), source.synthesizedTexts)
        assertEquals(0, engine.playbackFailures.replayCache.size)
        assertTrue(player.itemCount > 0)
        assertFalse(engine.playingPreparedVoiceId.value == null)

        player.finishCurrentItem()
        advanceUntilIdle()

        assertEquals(1, engine.currentSentenceIndex)
        assertEquals("Missing two.", engine.currentSentence.value?.text)
        assertNull(engine.playingPreparedVoiceId.value)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `prepared files deleted under the playlist read on live instead of stopping`() = runTest {
        val texts = listOf("Prepared one.", "Prepared two.")
        source.install(bookId, serverId, href, texts, PreparedVoiceSettings("kokoro:heart", null, 1f, 1f), listOf(1_000L, 1_500L))
        val engine = createEngine()
        val failures = collectFailures(engine)
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(texts.mapIndexed { index, text -> sentence(text, index) })
        play(engine, voiceId = "en-us", rate = 1f, pitch = 1f)
        advanceUntilIdle()
        startedPlaying()
        assertEquals(0, source.synthesisCalls)

        // "Prepare again with en-us" wipes the other voice's files the player already holds.
        source.wipe()
        player.reportError(IllegalStateException("Source error", FileNotFoundException("1.m4a")))
        advanceUntilIdle()

        assertTrue(failures.isEmpty())
        assertEquals(0, engine.currentSentenceIndex)
        assertEquals("Prepared one.", source.synthesizedTexts.first())
        assertNull(engine.playingPreparedVoiceId.value)

        // A file that goes missing again at the same sentence is a real failure.
        player.reportError(IllegalStateException("Source error", FileNotFoundException("live.wav")))
        advanceUntilIdle()
        assertEquals(TtsPlaybackFailureReason.PLAYER_ERROR, failures.single().reasonCode)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `the prepared chapter source log line names its voice speed and pitch`() {
        assertEquals(
            "source=prepared-other voice=kokoro:heart speed=1.50 pitch=1.20",
            preparedPlaybackSourceLogLine("prepared-other", "kokoro:heart", 1.5f, 1.2f),
        )
    }

    @Test
    fun `the engine logs System voice when an explicitly chosen saved recording used the default voice`() = runTest {
        val messages = mutableListOf<String>()
        val originalWriters = Logger.config.logWriterList
        val originalSeverity = Logger.config.minSeverity
        val writer = object : LogWriter() {
            override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
                if (tag == "TtsReadAloudEngine" && message.startsWith("source=prepared-other ")) messages += message
            }
        }
        Logger.addLogWriter(writer)
        Logger.setMinSeverity(Severity.Info)
        try {
            val text = "A saved System voice sentence."
            source.install(bookId, serverId, href, listOf(text), PreparedVoiceSettings(null, null, 1f, 1f), listOf(2_000L))
            val engine = createEngine()
            engine.setPlaybackInfo(playbackInfo())
            engine.setSentences(listOf(sentence(text)))
            play(engine, voiceId = "en-us", rate = 1f, pitch = 1f)

            assertEquals(listOf("source=prepared-other voice=system"), messages.map { it.substringBefore(" speed=") })
            assertEquals(0, source.synthesisCalls)
        } finally {
            Logger.setLogWriters(originalWriters)
            Logger.setMinSeverity(originalSeverity)
        }
    }

    @Test
    fun `starting prepared playback starts the falling-behind line afresh`() = runTest {
        // RA-3 review: "Use prepared audio" mid-chapter, after live reading fell behind.
        val text = "A prepared sentence."
        source.install(bookId, serverId, href, listOf(text), PreparedVoiceSettings("kokoro:heart", null, 1f, 1f), listOf(2_000L))
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence(text)))
        repeat(3) { i -> underruns.noteSentence(waitMs = 5_000, atMs = i * 1_000L) }
        assertTrue(underruns.isFallingBehind.value)

        play(engine, voiceId = "en-us", rate = 1f, pitch = 1f)

        assertEquals(0, source.synthesisCalls, "the chapter played from its prepared audio")
        assertFalse(underruns.isFallingBehind.value)
    }

    @Test
    fun `RA-56 - live Supertonic at 2 point 0 plays its 1 point 5 clip at 2 point 0 over 1 point 5 - at 1 point 2 unchanged`() = runTest {
        val text = "A live sentence."
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence(text)))

        play(engine, voiceId = "supertonic:9", rate = 2f, pitch = 1f)
        startedPlaying()

        assertEquals(2f / 1.5f, player.speed, 0.001f, "the player supplies what synthesis does not")
        assertEquals(750L, engine.currentSentenceDurationMs.value, "the 1 s clip lasts 0.75 s at 2.0x")

        play(engine, voiceId = "supertonic:9", rate = 1.2f, pitch = 1f)
        startedPlaying()

        assertEquals(1f, player.speed, "at 1.2 synthesis does it all")
    }

    @Test
    fun `RA-56 - live Kokoro at 2 point 0 is unchanged - player 1 point 0`() = runTest {
        val text = "A live sentence."
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence(text)))

        play(engine, voiceId = "kokoro:heart", rate = 2f, pitch = 1f)
        startedPlaying()

        assertEquals(1f, player.speed)
    }

    @Test
    fun `RA-56 - a Supertonic chapter prepared at 2 point 0 now holds 1 point 5 audio and plays at 2 point 0 over 1 point 5`() = runTest {
        val text = "A prepared sentence."
        val saved = PreparedVoiceSettings("supertonic:9", null, 2f, 1f)
        source.install(bookId, serverId, href, listOf(text), saved, listOf(3_000L), synthesisRate = 1.5f)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence(text)))

        play(engine, voiceId = "supertonic:9", rate = 2f, pitch = 1f)
        startedPlaying()

        assertEquals(2f / 1.5f, player.speed, 0.001f)
    }

    @Test
    fun `RA-56 - a Supertonic chapter prepared at 2 point 0 before the cap still plays its real 2 point 0 audio at 1 point 0`() = runTest {
        val text = "A prepared sentence."
        val saved = PreparedVoiceSettings("supertonic:9", null, 2f, 1f)
        // An older build hashed and made the audio at 2.0 itself (F20b D).
        source.install(bookId, serverId, href, listOf(text), saved, listOf(3_000L), synthesisRate = 2f)
        assertEquals(listOf("supertonic:9|null|2.0|1.0|$text"), source.installedKeys)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(sentence(text)))

        play(engine, voiceId = "supertonic:9", rate = 2f, pitch = 1f)
        startedPlaying()

        assertEquals(0, source.synthesisCalls, "the old prepared audio is played, not thrown away")
        assertEquals(1, source.preparedLookups)
        assertEquals(1f, player.speed)
        assertEquals(3_000L, engine.currentSentenceDurationMs.value)
    }

    @Test
    fun `F20b B - a start partway into a live Supertonic 2 point 0 sentence seeks in the clip's own time`() = runTest {
        val texts = listOf("The first sentence.", "The second sentence.")
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(texts.mapIndexed { index, text -> sentence(text, index) })
        engine.playFrom(index = 0, voiceId = "supertonic:9", rate = 2f, pitch = 1f, showPlaybackNotification = true)
        advanceUntilIdle()
        startedPlaying()
        advanceUntilIdle()

        // 60% into sentence 2 on the lock screen's (2.0x) timeline: 60% into its 1 s clip.
        val timeline = checkNotNull(mediaSession.lastTimeline)
        mediaSession.requestChapterPosition(timeline.chapterPositionMs(1, sentencePositionMs = 600, sentenceDurationMs = 1_000))
        advanceUntilIdle()
        startedPlaying()

        assertEquals(1, engine.currentSentenceIndex)
        assertEquals(600L, player.seekedToMs, "the seek is in the clip's time, not the 0.75 s shown")
    }

    private val bookId = "book"
    private val mediaSession = FakeReadAloudMediaSession()
    private val serverId = "server"
    private val href = "chapter.xhtml"

    private val underruns = TtsSynthesisUnderrunRecord()

    private fun TestScope.createEngine() = TtsReadAloudEngine(
        underruns = underruns,
        synthesizer = FakeTtsSynthesizer(),
        audioGenerator = source,
        mediaSession = mediaSession,
        playerProvider = FakeTtsEnginePlayerProvider(player),
        mainContext = StandardTestDispatcher(testScheduler) +
            CoroutineExceptionHandler { _, error -> errors += error },
    ).also { engine = it }

    private suspend fun TestScope.play(engine: TtsReadAloudEngine, voiceId: String?, rate: Float, pitch: Float) {
        engine.playFrom(
            index = 0,
            voiceId = voiceId,
            rate = rate,
            pitch = pitch,
            showPlaybackNotification = false,
        )
        advanceUntilIdle()
    }

    private fun TestScope.collectFailures(engine: TtsReadAloudEngine): List<TtsReadAloudEngine.PlaybackFailure> {
        val collected = mutableListOf<TtsReadAloudEngine.PlaybackFailure>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.playbackFailures.collect { failure -> collected += failure }
        }
        return collected
    }

    private fun startedPlaying() {
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
    }

    private fun playbackInfo() = TtsPlaybackInfo(
        serverId = serverId,
        bookUuid = bookId,
        bookType = BookType.EBOOK,
        bookTitle = "Book",
        chapterTitle = "Chapter",
        coverArtwork = null,
        chapterHref = href,
    )

    private fun sentence(text: String, index: Int = 0) = TtsSentence(index, "p$index", text)
}

internal class PreparedSentenceAudioSource(private val directory: Path) : TtsSentenceAudioSource {
    private var chapter: TtsPreparedChapterPlayback? = null
    private val audio = mutableMapOf<String, Path>()
    private var missingIndices = emptySet<Int>()
    var synthesisCalls = 0
        private set
    var preparedLookups = 0
        private set
    val synthesizedTexts = mutableListOf<String>()
    /** The sentence texts the engine last asked the prepared store about. */
    var lookedUpTexts: List<String> = emptyList()
        private set
    var installedKeys: List<String> = emptyList()
        private set

    /** The priming recorded for every prepared file (RA-25). */
    var primingUs: Long? = null

    /** RA-15: the reader's sentence [index] no longer matches what was prepared. */
    fun forgetPrepared(index: Int) {
        val current = checkNotNull(chapter)
        chapter = current.copy(
            keys = current.keys.mapIndexed { at, key -> key.takeIf { at != index } },
            durationsMs = current.durationsMs.mapIndexed { at, durationMs -> if (at == index) 0L else durationMs },
        )
    }

    /** What the store's wipe does: the files are gone and the chapter has no prepared audio. */
    fun wipe() {
        audio.values.forEach { it.deleteTestTree() }
        audio.clear()
        chapter = null
    }

    fun install(
        bookId: String,
        serverId: String,
        chapterHref: String,
        texts: List<String>,
        settings: PreparedVoiceSettings,
        durationsMs: List<Long>,
        readLive: Boolean = false,
        missingIndices: Set<Int> = emptySet(),
        synthesisRate: Float = settings.rate,
    ) {
        this.missingIndices = missingIndices
        val keys = texts.map { text ->
            preparedKeyForPlayback(text, settings.voiceId, settings.modelVersion, synthesisRate, settings.pitch, language = null)
        }
        installedKeys = keys
        chapter = TtsPreparedChapterPlayback(
            bookId = bookId,
            serverId = serverId,
            chapterHref = chapterHref,
            voiceId = settings.voiceId,
            modelVersion = settings.modelVersion,
            rate = settings.rate,
            pitch = settings.pitch,
            keys = keys,
            durationsMs = durationsMs,
            readLive = readLive,
            synthesisRate = synthesisRate,
        )
        keys.forEachIndexed { index, key ->
            if (index !in missingIndices) audio[key] = (directory / "$index.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        }
    }

    override fun preparedKeyForPlayback(
        text: String,
        voiceId: String?,
        modelVersion: String?,
        rate: Float,
        pitch: Float,
        language: String?,
    ): String = "$voiceId|$modelVersion|$rate|$pitch|$text"

    override suspend fun preparedChapterForPlayback(
        bookId: String,
        serverId: String?,
        chapterHref: String,
        texts: List<String>,
        language: String?,
    ): TtsPreparedChapterPlayback? = also { lookedUpTexts = texts }.let { chapter }?.takeIf { source ->
        source.bookId == bookId && source.serverId == serverId && source.chapterHref == chapterHref &&
            source.keys.size == texts.size
    }

    override suspend fun preparedAudioForPlayback(
        bookId: String,
        serverId: String?,
        chapterHref: String,
        key: String,
    ): TtsSynthesisResult? {
        preparedLookups++
        val file = audio[key] ?: return null
        return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, file, durationMs = 1_000L, primingUs = primingUs)
    }

    override fun preparedKeyOrNull(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): String =
        "$text|$voiceId|$rate|$pitch"

    override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): TtsSynthesisResult {
        synthesisCalls++
        synthesizedTexts += text
        val file = (directory / "live-${synthesisCalls}.wav").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, file, durationMs = 1_000L)
    }
}
