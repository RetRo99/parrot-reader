package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath
import okio.Path
import com.retro99.reader.ui.playback.MediaPlaybackController
import com.retro99.base.server.LOCAL_SERVER_ID
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class TtsPreparedPitchIdentityTest {
    private val root = Files.createTempDirectory("tts-prepared-pitch").toFile()

    @AfterTest
    fun cleanup() {
        Dispatchers.resetMain()
        root.deleteRecursively()
    }

    @Test
    fun `playback finds manually prepared audio by selected settings pitch`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))

        val cases = listOf(
            Triple("system", null, 1f),
            Triple("system", null, 1.4f),
            Triple("${SUPERTONIC_VOICE_PREFIX}0", "model-v1", 1f),
            Triple("${SUPERTONIC_VOICE_PREFIX}0", "model-v1", 1.4f),
        )
        for ((actualCase, values) in cases.withIndex()) {
            val (actualVoiceId, actualModelVersion, actualPitch) = values
            val settings = PreparedVoiceSettings(actualVoiceId, actualModelVersion, 1f, actualPitch)
            val id = PreparedChapterId("book-$actualCase", LOCAL_SERVER_ID, "chapter.xhtml")
            val store = TtsPreparedStore(File(root, "prepared-$actualCase"))
            val cache = TtsAudioCacheStore(File(root, "cache-$actualCase").apply { mkdirs() }.toOkioPath())
            val synthesizer = PitchIdentitySynthesizer()
            val audioGenerator = TtsAudioGeneratorCore(
                synthesizer = synthesizer,
                cache = cache,
                prepared = store,
                encoder = TtsPreparedAudioEncoder { _, _ -> error("prepared hit must not encode") },
            )
            val sentence = "Same sentence."
            val key = audioGenerator.preparedKey(sentence, actualVoiceId, 1f, actualPitch, language = null)
            store.begin(id, settings, listOf(key))
            val preparedFile = File(root, "prepared-$actualCase.m4a").apply { writeBytes(byteArrayOf(8, 9)) }
            store.add(id, key, preparedFile, durationMs = 1_000)
            store.markComplete(id)

            val player = FakeTtsEnginePlayer()
            val engine = TtsReadAloudEngine(
                synthesizer = synthesizer,
                audioGenerator = audioGenerator,
                mediaSession = FakeReadAloudMediaSession(),
                playerProvider = FakeTtsEnginePlayerProvider(player),
                mainContext = StandardTestDispatcher(testScheduler),
            )
            try {
                engine.setSentences(listOf(TtsSentence(0, "p0", sentence)))
                engine.playFrom(
                    index = 0,
                    voiceId = actualVoiceId,
                    rate = 1f,
                    pitch = actualPitch,
                    showPlaybackNotification = false,
                )

                assertEquals(
                    store.lookup(id, key)?.file,
                    player.queuedItems.single().file,
                    "live playback must find the prepared key for $actualVoiceId at pitch $actualPitch",
                )
                assertEquals(
                    if (actualVoiceId.neuralVoicePackage() == null) 1f else actualPitch,
                    player.pitch,
                )
                assertEquals(0, synthesizer.calls)
            } finally {
                engine.close()
            }
        }
    }

    private class PitchIdentitySynthesizer : TtsSynthesizer {
        var calls = 0

        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long) = true
        override fun availableVoices() = emptyList<TtsVoice>()
        override fun defaultVoice(): TtsVoice? = null
        override fun activeModelVersion(voiceId: String?) =
            if (voiceId?.startsWith(SUPERTONIC_VOICE_PREFIX) == true) "model-v1" else null

        override suspend fun synthesize(
            text: String,
            voiceId: String?,
            rate: Float,
            pitch: Float,
            outputFile: Path,
            language: String?,
        ): TtsSynthesisResult {
            calls++
            outputFile.writeBytes(byteArrayOf(1, 2, 3))
            return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile, durationMs = 1_000)
        }

        override fun stop() = Unit
        override suspend fun release() = Unit
    }
}
