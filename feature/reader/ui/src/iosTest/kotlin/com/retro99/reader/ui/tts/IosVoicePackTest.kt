@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import com.retro99.analytics.testing.RecordingAnalytics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * R9, plan 3.3 on iPhone: the pack root in Application Support is kept out of iCloud backup, and
 * a download is refused before it starts when free space is short. Resuming at a `.part` file and
 * delete removing the version folder are TtsModelStoreTest's, which runs here too.
 */
class IosVoicePackTest {

    private val fs = FileSystem.SYSTEM
    private val directory = TtsModelDirectory()
    private val packRoot: Path get() = directory.path / TtsModelStore.MODELS_DIR_NAME / PACK
    private val server = TtsModelStoreServer()

    @AfterTest
    fun tearDown() {
        server.stop()
        fs.deleteRecursively(packRoot)
    }

    @Test
    fun `the pack root is excluded from iCloud backup after an install`() = runBlocking {
        // Given a small pack published on the fake GitHub host
        val model = ByteArray(4_096) { index -> index.toByte() }
        server.putAsset(VERSION, MODEL, model)
        server.manifestBody = """{"schemaVersion":1,"models":[{"id":"$PACK","version":"$VERSION","files":[""" +
            """{"url":"${server.assetUrl(VERSION, MODEL)}","path":"$MODEL","size":${model.size},""" +
            """"sha256":"${TtsModelStoreServer.sha256(model)}"}]}]}"""
        val store = TtsModelStore(
            rootDirectory = directory.path,
            manifestUrl = server.manifestAddress,
            client = server.client,
            now = { 0L },
            usableSpaceBytes = directory::availableBytes,
            analytics = RecordingAnalytics(),
            hardLink = directory::hardLink,
            logInfo = {},
            logWarning = { _, _ -> },
            extraPacks = listOf(TtsPackRules(PACK) { dir -> fs.exists(dir / MODEL) }),
        )

        // When
        val installed = store.ensureModel(PACK, { dir -> dir / MODEL }, fs::exists, null, false)

        // Then
        assertNotNull(installed)
        assertTrue(fs.exists(packRoot / VERSION / MODEL))
        val root = directory.path / TtsModelStore.MODELS_DIR_NAME
        val flag = NSURL.fileURLWithPath(root.toString())
            .resourceValuesForKeys(listOf(NSURLIsExcludedFromBackupKey), null)
            ?.get(NSURLIsExcludedFromBackupKey) as? NSNumber
        assertEquals(true, flag?.boolValue)
    }

    @Test
    fun `a download is refused before it starts when free space is short`() = runBlocking {
        // Given 100 MB free for a 162 MB pack
        val synthesizer = FakePackSynthesizer(packBytes = 162_000_000L)
        val stateHolder = TtsVoicePreparationStateHolder()
        var keptAlive = false
        val platform = IosReadAloudPlatform(
            synthesizer, stateHolder, freeBytes = { 100_000_000L },
            scope = CoroutineScope(Dispatchers.Default),
            keepAlive = { keptAlive = true; {} },
        )
        stateHolder.begin(NeuralVoicePackage.KOKORO, TtsPreparationProgress.Downloading(0L, null))

        // When
        platform.startVoicePreparation(HEART, updateToLatest = false)

        // Then
        val needed = 162_000_000L + TtsModelStore.DISK_MARGIN_BYTES
        assertEquals(TtsVoicePreparationState.Failed(NeuralVoicePackage.KOKORO, needed), stateHolder.state.value)
        assertFalse(synthesizer.prepared)
        assertFalse(keptAlive)
    }

    @Test
    fun `a download with room runs inside a background task that ends with it`() = runBlocking {
        // Given
        val synthesizer = FakePackSynthesizer(packBytes = 162_000_000L)
        val stateHolder = TtsVoicePreparationStateHolder()
        var began = 0
        var ended = 0
        val platform = IosReadAloudPlatform(
            synthesizer, stateHolder, freeBytes = { 1_000_000_000L },
            scope = CoroutineScope(Dispatchers.Default),
            keepAlive = { began++; { ended++ } },
        )
        stateHolder.begin(NeuralVoicePackage.KOKORO, TtsPreparationProgress.Downloading(0L, null))

        // When
        platform.startVoicePreparation(HEART, updateToLatest = false)
        val end = withTimeout(5_000) { stateHolder.state.first { state -> state !is TtsVoicePreparationState.Running } }

        // Then
        assertEquals(TtsVoicePreparationState.Complete(NeuralVoicePackage.KOKORO), end)
        assertTrue(synthesizer.prepared)
        assertEquals(1, began)
        withTimeout(5_000) { while (ended == 0) kotlinx.coroutines.delay(10) }
        assertEquals(1, ended)
    }

    @Test
    fun `QA-BUG-0196 - cancelling a download stops it and the pack goes back to idle`() = runBlocking {
        val synthesizer = FakePackSynthesizer(packBytes = 162_000_000L, hangs = true)
        val stateHolder = TtsVoicePreparationStateHolder()
        var ended = 0
        val platform = IosReadAloudPlatform(
            synthesizer, stateHolder, freeBytes = { 1_000_000_000L },
            scope = CoroutineScope(Dispatchers.Default),
            keepAlive = { { ended++ } },
        )
        stateHolder.begin(NeuralVoicePackage.KOKORO, TtsPreparationProgress.Downloading(0L, null))
        platform.startVoicePreparation(HEART, updateToLatest = false)
        withTimeout(5_000) { while (!synthesizer.started) kotlinx.coroutines.delay(10) }

        platform.cancelVoicePreparation(NeuralVoicePackage.KOKORO)
        val end = withTimeout(5_000) { stateHolder.state.first { state -> state !is TtsVoicePreparationState.Running } }

        assertEquals(TtsVoicePreparationState.Idle, end)
        assertTrue(synthesizer.cancelled, "the download itself was cancelled")
        withTimeout(5_000) { while (ended == 0) kotlinx.coroutines.delay(10) }
    }

    private class FakePackSynthesizer(private val packBytes: Long, private val hangs: Boolean = false) :
        NeuralTtsSynthesizer by UnavailableNeuralSynthesizer {
        var prepared = false
        var started = false
        var cancelled = false

        override fun availableVoices(): List<TtsVoice> =
            KOKORO_VOICES.map { voice -> voice.copy(isDownloaded = false, downloadSizeBytes = packBytes) }

        override suspend fun prepareVoice(
            voiceId: String?,
            updateToLatest: Boolean,
            onProgress: (TtsPreparationProgress) -> Unit,
        ): Boolean {
            started = true
            if (hangs) {
                try {
                    kotlinx.coroutines.awaitCancellation()
                } catch (error: kotlinx.coroutines.CancellationException) {
                    cancelled = true
                    throw error
                }
            }
            prepared = true
            return true
        }
    }

    private companion object {
        const val PACK = "r9testpack"
        const val VERSION = "v1"
        const val MODEL = "model.bin"
        const val HEART = "kokoro:3"
    }
}
