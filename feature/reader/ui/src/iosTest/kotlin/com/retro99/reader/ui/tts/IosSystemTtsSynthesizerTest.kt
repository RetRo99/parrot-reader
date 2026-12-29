@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import com.retro99.reader.ui.navigator.TtsPreviewState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path
import platform.AVFAudio.AVAudioFile
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.NSURL
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosSystemTtsSynthesizerTest {

    private val synthesizer = IosSystemTtsSynthesizer()
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "ios-system-tts-test-${Random.nextLong().toULong()}"

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    @Test
    fun `synthesizes a sentence into an audible file`() = withEnglishVoice { voiceId ->
        val file = dir / "fox.wav"
        val result = synthesizer.synthesize(SENTENCE, voiceId, 1f, 1f, file, language = null)

        assertEquals(TtsSynthesisStatus.SUCCESS, result.status, result.error)
        assertEquals(file, result.file)
        assertTrue(FileSystem.SYSTEM.exists(file))
        val stats = file.stats()
        println("R4 sample: $voiceId rate 1.0 -> $stats, reported ${result.durationMs} ms")
        assertTrue(stats.durationMs > 500, "duration ${stats.durationMs} ms")
        assertTrue(stats.peak > SILENCE, "peak ${stats.peak}")
    }

    @Test
    fun `rate 1_5 gives a shorter file than 1_0`() = withEnglishVoice { voiceId ->
        val normal = synthesizer.synthesize(SENTENCE, voiceId, 1f, 1f, dir / "normal.wav", language = null)
        val fast = synthesizer.synthesize(SENTENCE, voiceId, 1.5f, 1f, dir / "fast.wav", language = null)
        val normalMs = (dir / "normal.wav").stats().durationMs
        val fastMs = (dir / "fast.wav").stats().durationMs
        println("R4 sample: rate 1.0 -> $normalMs ms, rate 1.5 -> $fastMs ms")
        assertEquals(TtsSynthesisStatus.SUCCESS, normal.status)
        assertEquals(TtsSynthesisStatus.SUCCESS, fast.status)
        assertTrue(fastMs < normalMs, "1.5x $fastMs ms vs 1.0x $normalMs ms")
        assertTrue(normalMs.toFloat() / fastMs in 1.2f..2f, "1.5x should sound about 1.5 times as fast")
    }

    @Test
    fun `an unknown voice id falls back to the language default`() = withEnglishVoice {
        val file = dir / "fallback.wav"
        val result = synthesizer.synthesize(SENTENCE, "com.apple.voice.nope.en-US.Nobody", 1f, 1f, file, language = null)

        assertEquals(TtsSynthesisStatus.SUCCESS, result.status, result.error)
        assertTrue(file.stats().durationMs > 500)
        assertNull(synthesizer.resolveSystemVoiceIdentity("com.apple.voice.nope.en-US.Nobody"))
        assertNotNull(synthesizer.defaultVoice())
    }

    @Test
    fun `a cancelled job deletes its partial file`() = withEnglishVoice { voiceId ->
        val file = dir / "cancelled.wav"
        val job = CoroutineScope(Dispatchers.Default).async {
            synthesizer.synthesize(LONG_TEXT, voiceId, 0.5f, 1f, file, language = null)
        }
        // Cancel once the render has started writing.
        var waited = 0
        while (!FileSystem.SYSTEM.exists(file) && waited++ < 200) delay(10)
        job.cancel()
        runCatching { job.await() }

        assertTrue(job.isCancelled)
        assertFalse(FileSystem.SYSTEM.exists(file), "partial file left behind")
    }

    @Test
    fun `stop completes the job as cancelled and deletes its file`() = withEnglishVoice { voiceId ->
        val file = dir / "stopped.wav"
        val job = CoroutineScope(Dispatchers.Default).async {
            synthesizer.synthesize(LONG_TEXT, voiceId, 0.5f, 1f, file, language = null)
        }
        var waited = 0
        while (!FileSystem.SYSTEM.exists(file) && waited++ < 200) delay(10)
        synthesizer.stop()

        assertEquals(TtsSynthesisStatus.CANCELLED, job.await().status)
        assertFalse(FileSystem.SYSTEM.exists(file), "partial file left behind")
    }

    @Test
    fun `exact system synthesis refuses a changed identity`() = withEnglishVoice { voiceId ->
        val identity = assertNotNull(synthesizer.resolveSystemVoiceIdentity(voiceId))
        val moved = identity.copy(voiceName = "com.apple.voice.gone")

        val result = synthesizer.synthesizeExactSystem(SENTENCE, voiceId, 1f, 1f, moved, dir / "exact.wav", language = null)

        assertEquals(TtsSynthesisStatus.ERROR, result.status)
        assertFalse(FileSystem.SYSTEM.exists(dir / "exact.wav"))
    }

    @Test
    fun `an explicitly selected voice matches its inventory identity`() = withEnglishVoice { voiceId ->
        val offered = synthesizer.availableVoices().first { it.id == voiceId }
        val identity = assertNotNull(synthesizer.resolveSystemVoiceIdentity(voiceId))
        assertEquals(offered.id, identity.voiceName)
        assertEquals(offered.locale, identity.locale)
    }

    @Test
    fun `the voice list maps quality and names`() {
        val voices = synthesizer.availableVoices()
        val byQuality = voices.groupingBy { voice -> voice.quality }.eachCount()
        val languages = voices.map { voice -> voice.locale }.distinct().sorted()
        println("R4 voices: ${voices.size} voices, quality counts $byQuality, ${languages.size} locales $languages")
        voices.take(5).forEach { voice -> println("R4 voice: ${voice.id} | ${voice.name} | ${voice.quality}") }
        if (voices.isEmpty()) {
            println("SKIPPED: the simulator has no system voices")
            return
        }
        assertTrue(voices.all { voice -> voice.ownName?.isNotBlank() == true && voice.locale.isNotBlank() })
        assertTrue(voices.all { voice -> voice.quality in setOf(300, 400, 500) })
    }

    @Test
    fun `rate mapping puts 1_0 on the iOS default`() {
        assertEquals(0.5f, speechRate(1f))
        assertEquals(0f, speechRate(0.5f))
        assertEquals(0.59f, speechRate(1.5f), 0.005f)
        assertEquals(0.68f, speechRate(2f), 0.005f)
        assertEquals(speechRate(2f), speechRate(9f))
    }

    @Test
    fun `preview plays the synthesized file and goes idle at its end`() = withEnglishVoice { voiceId ->
        val output = FakeOutput()
        val preview = IosVoicePreview(synthesizer, output, dir / "preview.wav")

        assertTrue(preview.play(SENTENCE, voiceId, 1f, 1f))
        assertEquals(TtsPreviewState.SPEAKING, preview.state.value)
        assertTrue(FileSystem.SYSTEM.exists(assertNotNull(output.played)))
        output.onEnd?.invoke()
        assertEquals(TtsPreviewState.IDLE, preview.state.value)
        assertFalse(preview.play(" ", voiceId, 1f, 1f))
    }

    @Test
    fun `F20b A - a Supertonic preview at 2 point 0 is made at 1 point 5 and played at 2 point 0 over 1 point 5`() = kotlinx.coroutines.runBlocking {
        val rates = mutableListOf<Float>()
        val output = FakeOutput()
        val preview = IosVoicePreview(RateRecordingSynthesizer(rates), output, dir / "preview.wav")

        assertTrue(preview.play(SENTENCE, "supertonic:9", 2f, 1f))
        assertEquals(listOf(1.5f), rates)
        assertEquals(2f / 1.5f, output.speed, 0.001f)

        assertTrue(preview.play(SENTENCE, "kokoro:heart", 2f, 1f))
        assertEquals(listOf(1.5f, 2f), rates, "Kokoro unchanged")
        assertEquals(1f, output.speed)
    }

    private class RateRecordingSynthesizer(private val rates: MutableList<Float>) : TtsSynthesizer {
        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long) = true
        override fun availableVoices(): List<TtsVoice> = emptyList()
        override fun defaultVoice(): TtsVoice? = null
        override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?): TtsSynthesisResult {
            rates += rate
            return TtsSynthesisResult(status = TtsSynthesisStatus.SUCCESS, file = outputFile)
        }
        override fun stop() = Unit
        override suspend fun release() = Unit
    }

    private class FakeOutput : TtsPreviewAudioOutput {
        var played: Path? = null
        var speed: Float = 0f
        var onEnd: (() -> Unit)? = null
        override fun play(file: Path, speed: Float, onEnd: () -> Unit): Boolean {
            played = file
            this.speed = speed
            this.onEnd = onEnd
            return true
        }
        override fun stop() = Unit
    }

    /** Runs [block] off the main thread while the main run loop turns, in case iOS calls back there. */
    private fun withEnglishVoice(block: suspend (String) -> Unit) {
        val voice = AVSpeechSynthesisVoice.voiceWithLanguage("en-US")
        if (voice == null) {
            println("SKIPPED: the simulator has no en-US voice")
            return
        }
        var failure: Throwable? = null
        val job = CoroutineScope(Dispatchers.Default).launch {
            try {
                block(voice.identifier)
            } catch (error: Throwable) {
                failure = error
            }
        }
        while (!job.isCompleted) NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.01))
        failure?.let { throw it }
    }

    private data class Stats(val durationMs: Long, val peak: Float, val sampleRate: Double, val frames: Long)

    private fun Path.stats(): Stats {
        val file = AVAudioFile(forReading = NSURL.fileURLWithPath(toString()), error = null)
        val format = file.processingFormat
        val frames = file.length
        val buffer = AVAudioPCMBuffer(pCMFormat = format, frameCapacity = frames.toUInt())!!
        file.readIntoBuffer(buffer, error = null)
        val samples = buffer.floatChannelData!![0]!!
        var peak = 0f
        for (i in 0 until buffer.frameLength.toInt()) peak = maxOf(peak, abs(samples[i]))
        return Stats(frames * 1_000L / format.sampleRate.toLong(), peak, format.sampleRate, frames)
    }

    private companion object {
        const val SENTENCE = "The quick brown fox."
        const val SILENCE = 0.01f
        val LONG_TEXT = List(20) { "The quick brown fox jumps over the lazy dog." }.joinToString(" ")
    }
}
