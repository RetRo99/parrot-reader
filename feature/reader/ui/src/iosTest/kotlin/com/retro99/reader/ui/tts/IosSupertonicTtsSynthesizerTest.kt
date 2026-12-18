package com.retro99.reader.ui.tts

import com.retro99.analytics.testing.RecordingAnalytics
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** R10: no Supertonic download, load or speech on iPhone before its OpenRAIL-M terms are accepted. */
class IosSupertonicTtsSynthesizerTest {

    private val fs = FileSystem.SYSTEM
    private val directory = TtsModelDirectory()
    private val packDir = directory.path / TtsModelStore.MODELS_DIR_NAME / TtsModelStore.SUPERTONIC_MODEL_ID
    private val terms = object : SupertonicTermsStore {
        var accepted = false
        override fun hasAcceptedCurrentTerms() = accepted
        override fun acceptCurrentTerms() {
            accepted = true
        }
    }
    private var engineOpens = 0
    private val synthesizer = IosSupertonicTtsSynthesizer(
        modelManager = TtsModelManager(directory, TtsCacheDirectory(), RecordingAnalytics()),
        termsStore = terms,
        openEngine = { error("opened").also { engineOpens++ } },
    )

    @AfterTest
    fun tearDown() {
        fs.deleteRecursively(packDir)
    }

    @Test
    fun `without accepted terms preparing downloads nothing`() = runBlocking {
        // Given no pack and terms not accepted
        fs.deleteRecursively(packDir)
        val progress = mutableListOf<TtsPreparationProgress>()

        // When
        val prepared = synthesizer.prepareVoice("supertonic:0", updateToLatest = false) { progress += it }

        // Then nothing was fetched or written
        assertFalse(prepared)
        assertTrue(progress.isEmpty())
        assertFalse(fs.exists(packDir))
    }

    @Test
    fun `without accepted terms nothing is loaded or spoken`() = runBlocking {
        val out = directory.path / "supertonic-gate.wav"

        val result = synthesizer.synthesize("Hello.", "supertonic:0", 1f, 1f, out, language = null)
        val automatic = synthesizer.synthesizeIfDownloaded("Hello.", "supertonic:0", 1f, 1f, out, language = null)

        assertEquals(TtsSynthesisStatus.ERROR, result.status)
        assertEquals(TtsSynthesisStatus.ERROR, automatic.status)
        assertFalse(synthesizer.warmUp("supertonic:0"))
        assertFalse(synthesizer.isReady())
        assertEquals(0, engineOpens)
        assertFalse(fs.exists(out))
    }

    @Test
    fun `the ten Supertonic voices are offered with their pack state`() {
        val voices = synthesizer.availableVoices()

        assertEquals(10, voices.size)
        assertTrue(voices.all { voice -> voice.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC && voice.needsDownload })
    }
}
