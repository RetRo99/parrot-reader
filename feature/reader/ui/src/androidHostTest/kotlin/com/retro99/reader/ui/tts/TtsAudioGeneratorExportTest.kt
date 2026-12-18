package com.retro99.reader.ui.tts

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okio.Path
import okio.Path.Companion.toOkioPath

/** [TtsAudioGeneratorCore.exportSentenceAudio]: one sentence as an AAC file for an Anki deck. */
class TtsAudioGeneratorExportTest {

    private val directory: File = Files.createTempDirectory("tts-generator-export").toFile()
    private val cache = TtsAudioCacheStore(directory = directory.toOkioPath(), now = { 1_700_000_000_000L })
    private val prepared = TtsPreparedStore(File(directory, "prepared").apply { mkdirs() })
    private val synthesizer = FakeSynthesizer()
    private var encodes = 0
    private val encoder = TtsPreparedAudioEncoder { wav, output ->
        encodes++
        if (!wav.toFile().exists()) return@TtsPreparedAudioEncoder PreparedAudioEncoding.Failure
        output.toFile().writeBytes(byteArrayOf(9, 9, 9))
        PreparedAudioEncoding.Success(output, 1_000)
    }
    private val generator = TtsAudioGeneratorCore(synthesizer, cache, prepared, encoder)

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `a sentence is made and encoded to a temporary AAC file`() = runTest {
        val audio = assertNotNull(generator.exportSentenceAudio(TEXT, VOICE, 1f, 1f, "de"))

        assertTrue(audio.temporary)
        assertEquals("m4a", audio.file.name.substringAfterLast('.'))
        assertEquals(listOf<Byte>(9, 9, 9), audio.file.toFile().readBytes().toList())
        assertEquals("de", synthesizer.lastLanguage)
        assertEquals(1, synthesizer.calls)
    }

    @Test
    fun `the work files of a made sentence are gone but its AAC file`() = runTest {
        val audio = assertNotNull(generator.exportSentenceAudio(TEXT, VOICE, 1f, 1f, null))

        val left = directory.walkTopDown().filter { it.isFile }.map { it.name }.toList()
        assertTrue(left.any { it == audio.file.name }, "the AAC file stays for the caller")
        assertFalse(left.any { it.endsWith(".wav") }, "no WAV is left behind: $left")
    }

    @Test
    fun `prepared audio of the same sentence and voice is reused without synthesis`() = runTest {
        val id = PreparedChapterId("book", "local", "chapter.xhtml")
        val key = generator.preparedKey(TEXT, VOICE, 1f, 1f, language = null)
        prepared.begin(id, PreparedVoiceSettings(VOICE, null, 1f, 1f), listOf(key))
        val preparedFile = File(directory, "ready.m4a").apply { writeBytes(byteArrayOf(5, 5)) }
        prepared.add(id, key, preparedFile.toOkioPath(), durationMs = 900)

        val audio = assertNotNull(generator.exportSentenceAudio(TEXT, VOICE, 1f, 1f, null))

        assertFalse(audio.temporary, "the prepared file belongs to the reader's store")
        assertEquals(0, synthesizer.calls)
        assertEquals(0, encodes)
        assertTrue(audio.file.toFile().exists())
    }

    @Test
    fun `exporting leaves the prepared store as it was`() = runTest {
        val id = PreparedChapterId("book", "local", "chapter.xhtml")
        val before = prepared.state(id, PreparedVoiceSettings(VOICE, null, 1f, 1f))

        generator.exportSentenceAudio(TEXT, VOICE, 1f, 1f, null)

        assertEquals(before, prepared.state(id, PreparedVoiceSettings(VOICE, null, 1f, 1f)))
        assertNull(prepared.findAudio(generator.preparedKey(TEXT, VOICE, 1f, 1f, language = null)))
    }

    @Test
    fun `a sentence the voice cannot speak gives null and leaves no file`() = runTest {
        synthesizer.fail = true

        assertNull(generator.exportSentenceAudio(TEXT, VOICE, 1f, 1f, null))

        assertEquals(emptyList(), directory.walkTopDown().filter { it.isFile }.map { it.name }.toList())
    }

    @Test
    fun `a sentence that cannot be encoded gives null and leaves no file`() = runTest {
        val failing = TtsAudioGeneratorCore(synthesizer, cache, prepared, TtsPreparedAudioEncoder { _, _ -> PreparedAudioEncoding.Failure })

        assertNull(failing.exportSentenceAudio(TEXT, VOICE, 1f, 1f, null))

        assertEquals(emptyList(), directory.walkTopDown().filter { it.isFile }.map { it.name }.toList())
    }

    @Test
    fun `without an encoder there is no export audio`() = runTest {
        val none = TtsAudioGeneratorCore(synthesizer, cache, prepared, encoder = null)

        assertNull(none.exportSentenceAudio(TEXT, VOICE, 1f, 1f, null))
        assertEquals(0, synthesizer.calls)
    }

    @Test
    fun `a WAV the reader already cached is encoded and stays in the cache`() = runTest {
        generator.synthesize(TEXT, VOICE, 1f, 1f, null)
        assertEquals(1, synthesizer.calls)
        val cached = assertNotNull(generator.findCached(TEXT, VOICE, 1f, 1f))

        val audio = assertNotNull(generator.exportSentenceAudio(TEXT, VOICE, 1f, 1f, null))

        assertEquals(1, synthesizer.calls, "the cached sentence is not synthesized again")
        assertTrue(audio.temporary)
        assertTrue(cached.toFile().exists(), "the reader's cached WAV is not deleted")
    }

    @Test
    fun `chapter PCM uses the selected voice and keeps sentences in order`() = runTest {
        val progress = mutableListOf<Pair<Int, Int>>()
        val audio = renderChapterAudioExport(directory.toOkioPath(), "Chapter / 2", fakeChapterEncoder()) { wave ->
            generator.writeChapterExportWav(
                listOf(TEXT, "…", "Eine andere Zeile."), TtsVoice(VOICE, "Kokoro", "de", isNeural = true),
                1f, 1f, "de", wave,
            ) { completed, total -> progress.add(completed to total) }
        }

        val pcm = assertNotNull(PreparedPcmWav.read(audio))
        val bytes = audio.toFile().readBytes()
        assertEquals(88_200L, pcm.dataBytes)
        assertEquals(1.toByte(), bytes[pcm.dataOffset.toInt()])
        assertEquals(2.toByte(), bytes[pcm.dataOffset.toInt() + 44_100])
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
        assertEquals("de", synthesizer.lastLanguage)
        assertEquals("Chapter___2.m4a", audio.name)
        assertEquals(listOf(audio.name), directory.walkTopDown().filter { it.isFile }.map { it.name }.toList())
    }

    @Test
    fun `cancelling chapter synthesis removes its partial files`() = runTest {
        assertFailsWith<CancellationException> {
            renderChapterAudioExport(directory.toOkioPath(), "Chapter", fakeChapterEncoder()) { wave ->
                generator.writeChapterExportWav(
                    listOf(TEXT, "Eine andere Zeile."), TtsVoice(VOICE, "Kokoro", "de", isNeural = true),
                    1f, 1f, "de", wave,
                ) { completed, _ -> if (completed == 1) throw CancellationException() }
            }
        }
        assertTrue(directory.walkTopDown().none { it.isFile })
    }

    @Test
    fun `an encoder failure removes both source and partial output`() = runTest {
        assertFailsWith<IllegalStateException> {
            renderChapterAudioExport(directory.toOkioPath(), "Chapter", fakeChapterEncoder(fail = true)) { wave ->
                wave.toFile().writeBytes(byteArrayOf(1))
            }
        }
        assertTrue(directory.walkTopDown().none { it.isFile })
    }

    @Test
    fun `chapter export allows installed offline voices only`() {
        val neural = TtsVoice(VOICE, "Kokoro", "de", isNeural = true)
        assertTrue(neural.isChapterExportVoice(false))
        assertTrue(TtsVoice("device-voice", "Device voice", "en").isChapterExportVoice(false))
        assertFalse(neural.copy(isDownloaded = false).isChapterExportVoice(false))
        assertFalse(neural.copy(requiresNetwork = true).isChapterExportVoice(false))
        assertFalse(neural.copy(id = ENDPOINT_VOICE_ID).isChapterExportVoice(true))
        assertFalse(neural.copy(id = "supertonic:0").isChapterExportVoice(false))
        assertTrue(neural.copy(id = "supertonic:0").isChapterExportVoice(true))
    }

    private fun fakeChapterEncoder(fail: Boolean = false) = TtsPreparedAudioEncoder { wav, output ->
        wav.toFile().copyTo(output.toFile())
        if (fail) PreparedAudioEncoding.Failure else PreparedAudioEncoding.Success(output, 1_000)
    }

    private class FakeSynthesizer : TtsSynthesizer {
        var calls = 0
        var fail = false
        var lastLanguage: String? = null
        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long) = true
        override fun availableVoices(): List<TtsVoice> = emptyList()
        override fun defaultVoice(): TtsVoice? = null
        override suspend fun synthesize(
            text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?,
        ): TtsSynthesisResult {
            calls++
            lastLanguage = language
            if (fail) return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "no voice")
            outputFile.toFile().writeBytes(wavBytes(data = ByteArray(44_100) { calls.toByte() }))
            return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile)
        }
        override suspend fun synthesizeAutomatic(
            text: String, voiceId: String?, rate: Float, pitch: Float, expectedSystemIdentity: TtsSystemVoiceIdentity?,
            outputFile: Path, language: String?,
        ): TtsSynthesisResult = synthesize(text, voiceId, rate, pitch, outputFile, language)
        override fun stop() = Unit
        override suspend fun release() = Unit
    }

    private companion object {
        const val TEXT = "Der Hund schläft im Garten."
        const val VOICE = "kokoro:0"
    }
}
