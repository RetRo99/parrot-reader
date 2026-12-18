package com.retro99.reader.ui.tts

import com.retro99.saved.ui.QuoteClipRequest
import kotlinx.coroutines.runBlocking
import okio.Path
import okio.Path.Companion.toOkioPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuoteVoiceClipTest {

    @get:Rule val folder = TemporaryFolder()

    private val text = "It was the best of times. It was the worst of times. It was the age of wisdom. It was the age of foolishness."

    private class Source(val folder: File, val ms: Long, val extension: String = "m4a", val status: TtsSynthesisStatus = TtsSynthesisStatus.SUCCESS) : TtsSentenceAudioSource {
        val asked = mutableListOf<String>()
        var settings: List<Any?> = emptyList()
        override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): TtsSynthesisResult {
            asked += text
            settings = listOf(voiceId, rate, pitch, language)
            val file = File(folder, "s${asked.size}.$extension").apply { writeText("x") }
            return TtsSynthesisResult(status, file.toOkioPath(), durationMs = ms)
        }
    }

    private class Encoder(val ms: Long) : TtsPreparedAudioEncoder {
        val encoded = mutableListOf<Path>()
        override suspend fun encode(wav: Path, output: Path): PreparedAudioEncoding {
            encoded += wav
            output.toFile().writeText("aac")
            return PreparedAudioEncoding.Success(output, ms)
        }
    }

    private fun run(source: Source, encoder: TtsPreparedAudioEncoder = Encoder(1)) = runBlocking {
        val temporary = mutableListOf<File>()
        QuoteVoiceClip(source, encoder, folder.newFolder()).segments(QuoteClipRequest(text, "voice-1", 1.1f, 0.9f, "en"), temporary) to temporary
    }

    @Test
    fun `sentences after 60 seconds are never made`() {
        val source = Source(folder.newFolder(), ms = 20_000)
        val (clip, _) = run(source)
        assertEquals(3, source.asked.size)
        assertEquals(3, clip.segments.size)
        assertTrue(clip.limited)
    }

    @Test
    fun `a quote that fits is whole and not limited`() {
        val source = Source(folder.newFolder(), ms = 5_000)
        val (clip, _) = run(source)
        assertEquals(4, clip.segments.size)
        assertFalse(clip.limited)
    }

    @Test
    fun `the book's voice speed pitch and language reach the voice`() {
        val source = Source(folder.newFolder(), ms = 1_000)
        run(source)
        assertEquals(listOf("voice-1", 1.1f, 0.9f, "en"), source.settings)
    }

    @Test
    fun `one sentence longer than 60 seconds is cut at 60 seconds`() {
        val source = Source(folder.newFolder(), ms = 75_000)
        val (clip, _) = run(source)
        assertEquals(1, clip.segments.size)
        assertEquals(60_000_000L, clip.segments.single().toUs)
        assertTrue(clip.limited)
    }

    @Test
    fun `cached WAV sentences are encoded and the temporary files are listed for cleanup`() {
        val encoder = Encoder(4_000)
        val source = Source(folder.newFolder(), ms = 4_000, extension = "wav")
        val (clip, temporary) = run(source, encoder)
        assertEquals(4, encoder.encoded.size)
        assertEquals(4, clip.segments.size)
        assertEquals(4, temporary.size)
    }

    @Test
    fun `a sentence the voice cannot make means no clip`() {
        val (clip, _) = run(Source(folder.newFolder(), ms = 1_000, status = TtsSynthesisStatus.ERROR))
        assertTrue(clip.segments.isEmpty())
    }

    @Test
    fun `progress says which sentence of how many is being made`() = runBlocking {
        val seen = mutableListOf<Pair<Int, Int>>()
        QuoteVoiceClip(Source(folder.newFolder(), 5_000), Encoder(1), folder.newFolder())
            .segments(QuoteClipRequest(text), mutableListOf()) { done, total -> seen += done to total }
        assertEquals(listOf(1 to 4, 2 to 4, 3 to 4, 4 to 4), seen)
    }

    @Test
    fun `a blank quote means no clip`() = runBlocking {
        val clip = QuoteVoiceClip(Source(folder.newFolder(), 1_000), Encoder(1), folder.newFolder()).segments(QuoteClipRequest("  "), mutableListOf())
        assertTrue(clip.segments.isEmpty())
    }

    @Test
    fun `the clip file is named after the book and safe for every file system`() {
        assertEquals("Pride and Prejudice quote.m4a", clipFileName("Pride and Prejudice quote"))
        assertEquals("AC DC quote.m4a", clipFileName("AC/DC: quote"))
        assertEquals("quote.m4a", clipFileName(null))
        assertEquals("quote.m4a", clipFileName(" / "))
        assertEquals(80 + 4, clipFileName("x".repeat(200)).length)
    }
}
