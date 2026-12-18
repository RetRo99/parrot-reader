package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.analytics.testing.RecordingAnalytics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import okio.FileSystem
import okio.Path
import okio.use

/**
 * Pins what the voice pack store does: a clean install, a repeated call, a checksum that
 * does not match, a transfer cut short and resumed, an update installed side by side, an
 * update that fails, and a delete. Written against the Android-only store (run 4 seam) and
 * moved to common code with it (R12); the behaviour asserted is unchanged.
 *
 * The pack is a made-up one ("testpack") with two small files, because the real Kokoro and
 * Supertonic completeness rules demand a 100 MB model file. The manifest's addresses are
 * real trusted GitHub asset addresses — [TtsModelManifestValidator] still passes judgement
 * on them — answered by [TtsModelStoreServer]'s mock engine.
 */
class TtsModelStoreTest {

    private val fs = systemFileSystem
    private val root: Path = (FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "tts-model-store-${Random.nextLong().toULong()}")
        .also { directory -> fs.createDirectories(directory) }
        .let { directory -> fs.canonicalize(directory) }
    private val server = TtsModelStoreServer()
    private val analytics = RecordingAnalytics()

    private var nowMs: Long = Clock.System.now().toEpochMilliseconds()

    @AfterTest
    fun tearDown() {
        server.stop()
        fs.deleteRecursively(root)
    }

    // region characterization

    @Test
    fun `Kokoro is downloaded only when every front-end file is present so an espeak pack is not`() {
        val modelRoot = root / "tts-models/kokoro"
        val dir = modelRoot / "v1_0-test"
        fs.createDirectories(dir)
        fs.write(modelRoot / ".active") { writeUtf8(dir.name) }
        writeSparse(dir / "model.int8.onnx", 114_203_756L)
        writeText(dir / "voices.bin", "voices")
        writeText(dir / "tokens.txt", "tokens")
        // The pack as sherpa-onnx needed it: espeak-ng data and the two lexicons.
        fs.createDirectories(dir / "espeak-ng-data")
        writeText(dir / "lexicon-us-en.txt", "hello h")
        writeText(dir / "lexicon-gb-en.txt", "hello h")
        val store = newStore()

        assertFalse(store.isKokoroModelDownloaded())
        val missing = KOKORO_FRONT_END_FILES.filter { name -> !fs.exists(dir / name) }
        missing.forEach { name ->
            assertFalse(store.isKokoroModelDownloaded(), "complete without $name")
            writeText(dir / name, "x")
        }
        assertTrue(store.isKokoroModelDownloaded())
        assertNotNull(store.kokoroModelFilesIfPresent())
        writeText(dir / "cmudict.dict", "")
        assertFalse(store.isKokoroModelDownloaded())
    }

    @Test
    fun `the espeak-free Kokoro pack has its own manifest entry and Supertonic keeps its own`() {
        assertEquals("kokoro-misaki", TtsModelStore.manifestId(TtsModelStore.KOKORO_MODEL_ID))
        assertEquals("supertonic", TtsModelStore.manifestId(TtsModelStore.SUPERTONIC_MODEL_ID))
    }

    @Test
    fun `a clean install writes every file and marks the version active`() = runTest {
        // Given
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        val store = newStore()

        // When
        val files = store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false)

        // Then
        assertNotNull(files)
        assertBytes(MODEL_V1, files.model)
        assertBytes(TOKENS, files.tokens)
        assertEquals(VERSION_1, store.activeVersion(MODEL_ID))
        assertEquals(emptyList<String>(), partialFiles(VERSION_1))
    }

    @Test
    fun `a second ensure call downloads nothing and asks for no manifest`() = runTest {
        // Given
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        val store = newStore()
        assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
        val requestsAfterInstall = server.requests.size

        // When
        val files = store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false)

        // Then
        assertNotNull(files)
        assertEquals(requestsAfterInstall, server.requests.size)
    }

    @Test
    fun `a file whose checksum does not match is not installed and the call fails`() = runTest {
        // Given
        publishVersion(VERSION_1, modelBytes = MODEL_V1, modelSha256 = WRONG_SHA256)
        val store = newStore()

        // When
        val files = store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false)

        // Then
        assertNull(files)
        assertNull(store.activeVersion(MODEL_ID))
        assertFalse(fs.exists(versionDir(VERSION_1) / MODEL_NAME))
        assertEquals(emptyList<String>(), partialFiles(VERSION_1))
        assertEquals(
            TtsModelStore.MAX_DOWNLOAD_ATTEMPTS,
            server.requestsFor(VERSION_1, MODEL_NAME).size,
        )
    }

    @Test
    fun `a transfer cut short is resumed from the partial file and verified`() = runTest {
        // Given
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        server.truncateNextAnswer(VERSION_1, MODEL_NAME, afterBytes = MODEL_V1.size / 2)
        val store = newStore()

        // When
        val files = store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false)

        // Then
        assertNotNull(files)
        assertBytes(MODEL_V1, files.model)
        val attempts = server.requestsFor(VERSION_1, MODEL_NAME)
        assertEquals(2, attempts.size)
        assertNull(attempts[0].range)
        val resumedFrom = resumeOffset(attempts[1].range)
        assertTrue(
            resumedFrom in 1 until MODEL_V1.size,
            "resumed from $resumedFrom, expected inside 1..${MODEL_V1.size - 1}",
        )
        assertEquals(VERSION_1, store.activeVersion(MODEL_ID))
    }

    @Test
    fun `an update installs beside the old version and reuses files before it moves the marker`() =
        runTest {
            // Given
            publishVersion(VERSION_1, modelBytes = MODEL_V1)
            val store = newStore()
            assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
            publishVersion(VERSION_2, modelBytes = MODEL_V2)
            val markerWhileDownloading = mutableListOf<String?>()

            // When
            val files = store.ensureModel(
                MODEL_ID,
                ::testFiles,
                ::isComplete,
                { markerWhileDownloading += store.activeVersion(MODEL_ID) },
                true,
            )

            // Then
            assertNotNull(files)
            assertBytes(MODEL_V2, files.model)
            assertEquals(VERSION_2, store.activeVersion(MODEL_ID))
            assertTrue(
                markerWhileDownloading.isNotEmpty() &&
                    markerWhileDownloading.all { version -> version == VERSION_1 },
                "the marker moved while the new version was still downloading: " +
                    "$markerWhileDownloading",
            )
            // The unchanged file is reused, not fetched again: with no hard links it is
            // moved, so it is on disk once.
            assertEquals(
                emptyList<TtsModelStoreServer.Request>(),
                server.requestsFor(VERSION_2, TOKENS_NAME),
            )
            assertEquals(1, server.requestsFor(VERSION_2, MODEL_NAME).size)
            assertBytes(TOKENS, versionDir(VERSION_2) / TOKENS_NAME)
            assertBytes(MODEL_V1, versionDir(VERSION_1) / MODEL_NAME)
            assertFalse(fs.exists(versionDir(VERSION_1) / TOKENS_NAME))
        }

    @Test
    fun `an update with hard links keeps the old version whole and fetches only changed files`() =
        runTest {
            publishVersion(VERSION_1, modelBytes = MODEL_V1)
            val links = mutableListOf<String>()
            // A copy stands in for the platform link: both names end up with the bytes.
            val store = newStore(hardLink = { source, destination ->
                links += source.name
                fs.copy(source, destination)
                true
            })
            assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
            publishVersion(VERSION_2, modelBytes = MODEL_V2)

            assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, true))

            assertEquals(listOf(TOKENS_NAME), links)
            assertEquals(emptyList<TtsModelStoreServer.Request>(), server.requestsFor(VERSION_2, TOKENS_NAME))
            assertBytes(TOKENS, versionDir(VERSION_1) / TOKENS_NAME)
            assertBytes(TOKENS, versionDir(VERSION_2) / TOKENS_NAME)
        }

    @Test
    fun `an update with nothing changed moves every file and downloads none`() = runTest {
        // The Fold 3 case: the old folder already held the new pack's files.
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        val store = newStore()
        assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
        publishVersion(VERSION_2, modelBytes = MODEL_V1)

        val files = store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, true)

        assertNotNull(files)
        assertEquals(VERSION_2, store.activeVersion(MODEL_ID))
        assertEquals(emptyList<TtsModelStoreServer.Request>(), server.requestsFor(VERSION_2, MODEL_NAME))
        assertEquals(emptyList<TtsModelStoreServer.Request>(), server.requestsFor(VERSION_2, TOKENS_NAME))
        store.refreshManifestIfStale()
        assertEquals(listOf(TtsModelStore.ACTIVE_MARKER_NAME, "$VERSION_2/$MODEL_NAME", "$VERSION_2/$TOKENS_NAME").sorted(), filesLeftUnderModelRoot())
    }

    @Test
    fun `a failed update leaves the old version active and usable`() = runTest {
        // Given
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        val store = newStore()
        assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
        publishVersion(VERSION_2, modelBytes = MODEL_V2, modelSha256 = WRONG_SHA256)

        // When
        val files = store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, true)

        // Then
        assertNull(files)
        assertEquals(VERSION_1, store.activeVersion(MODEL_ID))
        val stillActive = store.activeModelFiles(MODEL_ID, ::testFiles, ::isComplete)
        assertNotNull(stillActive)
        assertBytes(MODEL_V1, stillActive.model)
        // The unchanged file was not moved out for a version that never came.
        assertBytes(TOKENS, stillActive.tokens)
    }

    @Test
    fun `deleteModel removes the pack and the marker`() = runTest {
        // Given
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        val store = newStore()
        assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))

        // When
        val deleted = store.deleteModel(MODEL_ID) { emptyList() }

        // Then
        assertTrue(deleted)
        assertNull(store.activeVersion(MODEL_ID))
        assertNull(store.activeModelFiles(MODEL_ID, ::testFiles, ::isComplete))
        assertFalse(fs.exists(modelRoot()))
    }

    // endregion

    // region R12: the store in common code

    @Test
    fun `packs installed before the move are still found where Android put them`() = runTest {
        // Given the folder exactly as the Android-only store left it on phones
        val models = root / "tts-models"
        val kokoro = models / "kokoro" / "1.1.0"
        fs.createDirectories(kokoro)
        fs.write(models / "kokoro" / ".active") { writeUtf8("1.1.0\n") }
        writeSparse(kokoro / "model.int8.onnx", 114_203_756L)
        writeText(kokoro / "voices.bin", "voices")
        writeText(kokoro / "tokens.txt", "tokens")
        KOKORO_FRONT_END_FILES.forEach { name -> writeText(kokoro / name, "x") }
        val supertonic = models / "supertonic" / "3.0.0"
        fs.createDirectories(supertonic)
        fs.write(models / "supertonic" / ".active") { writeUtf8("3.0.0") }
        writeSparse(supertonic / "duration_predictor.int8.onnx", 4L * 1024L * 1024L)
        writeSparse(supertonic / "text_encoder.int8.onnx", 31L * 1024L * 1024L)
        writeSparse(supertonic / "vector_estimator.int8.onnx", 71L * 1024L * 1024L)
        writeSparse(supertonic / "vocoder.int8.onnx", 21L * 1024L * 1024L)
        listOf("tts.json", "unicode_indexer.bin", "voice.bin").forEach { name -> writeText(supertonic / name, "x") }
        writeText(models / "manifest.json", OLD_MANIFEST)
        val store = newStore()

        // When / Then: both packs are installed at their old versions, from the old folders
        assertTrue(store.isKokoroModelDownloaded())
        assertTrue(store.isSupertonicModelDownloaded())
        assertEquals("1.1.0", store.activeKokoroVersion())
        assertEquals("3.0.0", store.activeSupertonicVersion())
        assertEquals(kokoro / "model.int8.onnx", store.kokoroModelFilesIfPresent()?.model)
        assertEquals(supertonic / "vocoder.int8.onnx", store.supertonicModelFilesIfPresent()?.vocoder)
        assertEquals(2_000L, store.kokoroDownloadSizeBytes())
        assertFalse(store.isKokoroUpdateAvailable())
        // And using them downloads nothing
        assertNotNull(store.ensureKokoroModel())
        assertNotNull(store.ensureSupertonicModel())
        assertEquals(emptyList(), server.requests)
    }

    @Test
    fun `an artur pack put in the pack folder is adopted and its size comes from the manifest`() = runTest {
        // Given a side-loaded pack (debug builds) and a manifest that lists it
        val models = root / "tts-models"
        val artur = models / "piper-sl-artur" / "20261114-1"
        fs.createDirectories(artur)
        writeSparse(artur / "sl_SI-artur-medium.onnx", 63_200_492L)
        writeText(artur / "sl_SI-artur-medium.onnx.json", "{}")
        writeText(models / "manifest.json", """{"schemaVersion":1,"models":[$ARTUR_ENTRY]}""")
        val store = newStore()

        // When / Then: it is found only once adopted, and nothing is downloaded
        assertFalse(store.isPiperArturModelDownloaded())
        assertEquals(artur / "sl_SI-artur-medium.onnx", store.piperArturModelFilesIfPresent()?.model)
        assertTrue(store.isPiperArturModelDownloaded())
        assertEquals("20261114-1", store.activePiperArturVersion())
        assertEquals(63_206_469L, store.piperArturDownloadSizeBytes())
        assertFalse(store.isPiperArturUpdateAvailable())
        assertEquals(emptyList(), server.requests)
    }

    @Test
    fun `an artur model that is too small to be the model is not taken as installed`() = runTest {
        val artur = root / "tts-models" / "piper-sl-artur" / "20261114-1"
        fs.createDirectories(artur)
        writeSparse(artur / "sl_SI-artur-medium.onnx", 1_000_000L)
        writeText(artur / "sl_SI-artur-medium.onnx.json", "{}")
        val store = newStore()
        assertNull(store.piperArturModelFilesIfPresent())
        assertFalse(store.isPiperArturModelDownloaded())
    }

    @Test
    fun `a part file left by an earlier run resumes with a Range request`() = runTest {
        // Given half of the model on disk from a run that was stopped
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        val half = MODEL_V1.size / 2
        fs.createDirectories(versionDir(VERSION_1))
        fs.write(versionDir(VERSION_1) / "$MODEL_NAME.part") { write(MODEL_V1, 0, half) }
        val store = newStore()

        // When
        val files = store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false)

        // Then only the rest was asked for and the whole file is right
        assertNotNull(files)
        val attempts = server.requestsFor(VERSION_1, MODEL_NAME)
        assertEquals(1, attempts.size)
        assertEquals(half, resumeOffset(attempts[0].range))
        assertBytes(MODEL_V1, files.model)
        assertEquals(emptyList<String>(), partialFiles(VERSION_1))
    }

    @Test
    fun `a bad sha256 leaves no file and no marker behind`() = runTest {
        // Given
        publishVersion(VERSION_1, modelBytes = MODEL_V1, modelSha256 = WRONG_SHA256)
        val store = newStore()

        // When
        assertNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))

        // Then
        assertEquals(emptyList<String>(), filesLeftUnderModelRoot())
        assertFalse(store.isKokoroModelDownloaded())
    }

    @Test
    fun `redirects are followed only to GitHub hosts over https`() = runTest {
        // Given a manifest address that redirects to the asset CDN, and one that redirects away
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        val cdn = "https://objects.githubusercontent.com/manifest.json"
        server.redirect(GOOD_REDIRECT, cdn)
        server.redirect(cdn, server.manifestAddress)
        server.redirect(BAD_REDIRECT, "https://example.com/manifest.json")
        server.redirect(PLAIN_HTTP_REDIRECT, "http://github.com/manifest.json")

        // When / Then
        assertNotNull(newStore(manifestUrl = GOOD_REDIRECT).ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
        fs.deleteRecursively(root / TtsModelStore.MODELS_DIR_NAME)
        assertNull(newStore(manifestUrl = BAD_REDIRECT).ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
        assertNull(newStore(manifestUrl = PLAIN_HTTP_REDIRECT).ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
        assertTrue(server.requests.none { request -> "example.com" in request.path || request.path.startsWith("http:") })
    }

    @Test
    fun `a zipped data folder is unpacked under its extractTo name`() = runTest {
        // Given a pack whose third file is a ZIP, as the espeak Kokoro pack has
        publishVersion(VERSION_1, modelBytes = MODEL_V1, zip = storedZip("data/" to null, "data/a.txt" to "alpha", "data/sub/b.txt" to "beta"))
        val store = newStore()

        // When
        val files = store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false)

        // Then
        assertNotNull(files)
        assertEquals("alpha", fs.read(versionDir(VERSION_1) / "data/a.txt") { readUtf8() })
        assertEquals("beta", fs.read(versionDir(VERSION_1) / "data/sub/b.txt") { readUtf8() })
        assertEquals(listOf("data", MODEL_NAME, TOKENS_NAME), fs.list(versionDir(VERSION_1)).map { child -> child.name }.sorted())
    }

    @Test
    fun `a ZIP entry outside its extractTo folder fails the install`() = runTest {
        // Given
        publishVersion(VERSION_1, modelBytes = MODEL_V1, zip = storedZip("data/a.txt" to "alpha", "elsewhere/x.txt" to "x"))
        val store = newStore()

        // When
        val files = store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false)

        // Then
        assertNull(files)
        assertNull(store.activeVersion(MODEL_ID))
        assertFalse(fs.exists(versionDir(VERSION_1) / "data"))
    }

    // endregion

    // region TTS-F04: the manifest wait

    @Test
    fun `a manifest host that never answers releases the caller inside about five seconds`() =
        runTest {
            // Given a cached manifest from yesterday and a host that accepts and goes quiet
            seedStaleCachedManifest(VERSION_1)
            val store = newStore(manifestUrl = server.silentAddress)

            // When
            val startedAt = TimeSource.Monotonic.markNow()
            store.refreshManifestIfStale()
            val elapsedMs = startedAt.elapsedNow().inWholeMilliseconds

            // Then
            assertTrue(
                elapsedMs <= MANIFEST_WAIT_BUDGET_MS,
                "refreshManifestIfStale took ${elapsedMs}ms, " +
                    "expected at most ${MANIFEST_WAIT_BUDGET_MS}ms",
            )
            assertEquals(VERSION_1, store.cachedManifest()?.model(MODEL_ID)?.version)
        }

    @Test
    fun `a manifest that answers inside the limit is used`() = runTest {
        // Given
        seedStaleCachedManifest(VERSION_1)
        publishVersion(VERSION_2, modelBytes = MODEL_V2)
        server.manifestDelayMs = 2_000L
        val store = newStore()

        // When
        val startedAt = TimeSource.Monotonic.markNow()
        store.refreshManifestIfStale()
        val elapsedMs = startedAt.elapsedNow().inWholeMilliseconds

        // Then
        assertTrue(elapsedMs >= 2_000L, "the answer was not waited for: ${elapsedMs}ms")
        assertEquals(VERSION_2, store.cachedManifest()?.model(MODEL_ID)?.version)
    }

    @Test
    fun `an answer that arrives after the deadline does not replace the cached manifest`() =
        runTest {
            // Given a host that answers later than the caller is willing to wait
            seedStaleCachedManifest(VERSION_1)
            publishVersion(VERSION_2, modelBytes = MODEL_V2)
            server.manifestDelayMs = 1_500L
            val store = newStore(manifestFetchTimeoutMs = 400L)

            // When
            store.refreshManifestIfStale()
            val versionOnReturn = store.cachedManifest()?.model(MODEL_ID)?.version

            // Then the caller keeps the cached manifest, and the late answer is dropped
            assertEquals(VERSION_1, versionOnReturn)
            realDelay(2_500L)
            assertEquals(VERSION_1, store.cachedManifest()?.model(MODEL_ID)?.version)
            assertEquals(VERSION_1, newStore().cachedManifest()?.model(MODEL_ID)?.version)
        }

    // endregion

    // region TTS-F05: what an abandoned download leaves behind

    @Test
    fun `after three failed attempts the partial is kept and a later call resumes from it`() =
        runTest {
            // Given a host that cuts every answer short
            publishVersion(VERSION_1, modelBytes = MODEL_V1)
            server.truncateEveryAnswer(VERSION_1, MODEL_NAME, afterBytes = MODEL_V1.size / 4)
            val store = newStore()

            // When all three attempts fail
            assertNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))

            // Then the bytes are still there to resume from
            assertEquals(listOf("$MODEL_NAME.part"), partialFiles(VERSION_1))
            val keptBytes = fs.metadata(versionDir(VERSION_1) / "$MODEL_NAME.part").size ?: 0L
            assertTrue(keptBytes > 0L)

            // And a later call resumes rather than starting over
            server.serveEveryAnswerWhole()
            assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
            val lastAttempt = server.requestsFor(VERSION_1, MODEL_NAME).last()
            assertEquals(keptBytes.toInt(), resumeOffset(lastAttempt.range))
            assertEquals(VERSION_1, store.activeVersion(MODEL_ID))
        }

    @Test
    fun `an incomplete folder of a version that is not current is deleted on a refresh`() =
        runTest {
            // Given leftovers from a version the manifest has moved on from
            publishVersion(VERSION_1, modelBytes = MODEL_V1)
            writePartial(OLD_VERSION, MODEL_NAME, ageMs = 0L)
            val store = newStore()

            // When
            store.refreshManifestIfStale()

            // Then
            assertFalse(fs.exists(versionDir(OLD_VERSION)), "the abandoned folder is still there")
        }

    @Test
    fun `an older complete folder goes once the active version is complete`() = runTest {
        // Given the active version, the previous one an update left, and a wreck
        publishVersion(VERSION_2, modelBytes = MODEL_V2)
        writeCompleteVersion(VERSION_1)
        writeCompleteVersion(VERSION_2)
        markActive(VERSION_2)
        writePartial(OLD_VERSION, MODEL_NAME, ageMs = 0L)
        val store = newStore()

        // When
        store.refreshManifestIfStale()

        // Then
        assertFalse(fs.exists(versionDir(OLD_VERSION)))
        assertFalse(fs.exists(versionDir(VERSION_1)))
        assertBytes(MODEL_V1, versionDir(VERSION_2) / MODEL_NAME)
        assertEquals(VERSION_2, store.activeVersion(MODEL_ID))
    }

    @Test
    fun `a complete folder is kept while the active version is not whole`() = runTest {
        publishVersion(VERSION_2, modelBytes = MODEL_V2)
        writeCompleteVersion(VERSION_1)
        writePartial(VERSION_2, MODEL_NAME, ageMs = 0L)
        markActive(VERSION_2)
        val store = newStore()

        store.refreshManifestIfStale()

        assertBytes(MODEL_V1, versionDir(VERSION_1) / MODEL_NAME)
        assertBytes(TOKENS, versionDir(VERSION_1) / TOKENS_NAME)
    }

    @Test
    fun `a current version partial is kept for a week and no longer`() = runTest {
        // Given two partials of the version the manifest is on
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        writePartial(VERSION_1, MODEL_NAME, ageMs = EIGHT_DAYS_MS)
        writePartial(VERSION_1, TOKENS_NAME, ageMs = SIX_DAYS_MS)
        val store = newStore()

        // When
        store.refreshManifestIfStale()

        // Then
        assertEquals(listOf("$TOKENS_NAME.part"), partialFiles(VERSION_1))
    }

    @Test
    fun `after an update the clean-up leaves only the active version`() =
        runTest {
            // Given an update, so both versions are on disk and one is active
            publishVersion(VERSION_1, modelBytes = MODEL_V1)
            val store = newStore()
            assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false))
            publishVersion(VERSION_2, modelBytes = MODEL_V2)
            assertNotNull(store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, true))
            // And a manifest that has moved on past both of them
            publishVersion(VERSION_3, modelBytes = MODEL_V2)

            // When
            store.refreshManifestIfStale()

            // Then
            assertFalse(fs.exists(versionDir(VERSION_1)))
            assertBytes(MODEL_V2, versionDir(VERSION_2) / MODEL_NAME)
            assertBytes(TOKENS, versionDir(VERSION_2) / TOKENS_NAME)
            assertEquals(VERSION_2, store.activeVersion(MODEL_ID))
            assertNotNull(store.activeModelFiles(MODEL_ID, ::testFiles, ::isComplete))
        }

    @Test
    fun `a clean-up during an install leaves the install's own files alone`() = runTest {
        // Given an install of the current version, served slowly
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        server.throttle(VERSION_1, MODEL_NAME, millisPerBlock = 700L)
        val store = newStore()
        val transferStarted = CompletableDeferred<Unit>()
        val install = CoroutineScope(Dispatchers.IO).async {
            store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, { update ->
                val downloaded = (update as? TtsPreparationProgress.Downloading)?.downloadedBytes
                if (downloaded != null && downloaded > 0L) transferStarted.complete(Unit)
            }, false)
        }
        awaitReal(transferStarted, "the transfer never started")

        // When the manifest moves on and a refresh sweeps while that install is running
        publishVersion(VERSION_2, modelBytes = MODEL_V2)
        fs.delete(root / TtsModelStore.MODELS_DIR_NAME / "manifest.json")
        store.refreshManifestIfStale()
        assertTrue(install.isActive, "the install was already over, the case proves nothing")

        // Then the install finishes and owns its directory
        val files = install.await()
        assertNotNull(files)
        assertBytes(MODEL_V1, files.model)
        assertEquals(VERSION_1, store.activeVersion(MODEL_ID))
    }

    // endregion

    // region TTS-F20: deleting a pack while it downloads

    @Test
    fun `deleting a pack while it downloads ends not installed with nothing running`() = runTest {
        // Given an install of the pack, served slowly
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        server.throttle(VERSION_1, MODEL_NAME, millisPerBlock = 700L)
        val store = newStore()
        val transferStarted = CompletableDeferred<Unit>()
        val install = CoroutineScope(Dispatchers.IO).async {
            store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, { update ->
                val downloaded = (update as? TtsPreparationProgress.Downloading)?.downloadedBytes
                if (downloaded != null && downloaded > 0L) transferStarted.complete(Unit)
            }, false)
        }
        awaitReal(transferStarted, "the transfer never started")

        // When the same pack is deleted mid-download
        assertTrue(install.isActive, "the install was already over, the case proves nothing")
        val deleted = store.deleteModel(MODEL_ID) { emptyList() }
        val installOutcome = runCatching { install.await() }

        // Then the pack is cleanly not installed and the install did not report success
        assertTrue(deleted)
        assertNull(
            installOutcome.getOrNull(),
            "the install reported success after the pack was deleted",
        )
        assertNull(store.activeVersion(MODEL_ID))
        assertNull(store.activeModelFiles(MODEL_ID, ::testFiles, ::isComplete))
        assertEquals(emptyList<String>(), filesLeftUnderModelRoot())
    }

    // endregion

    // region QA-BUG-0196: the sheet's Cancel leaves nothing behind

    @Test
    fun `QA-BUG-0196 - a cancel before the first byte leaves no files and no marker`() = runTest {
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        server.throttle(VERSION_1, MODEL_NAME, millisPerBlock = 700L)
        val store = newStore()
        val install = CoroutineScope(Dispatchers.IO).async {
            store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false)
        }

        install.cancelAndJoin()

        assertNull(store.activeVersion(MODEL_ID))
        assertEquals(emptyList<String>(), filesLeftUnderModelRoot())
    }

    @Test
    fun `QA-BUG-0196 - a cancel half way through the model file deletes its partial file`() = runTest {
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        server.throttle(VERSION_1, MODEL_NAME, millisPerBlock = 700L)
        val store = newStore()
        val transferStarted = CompletableDeferred<Unit>()
        val install = CoroutineScope(Dispatchers.IO).async {
            store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, { update ->
                if ((update as? TtsPreparationProgress.Downloading)?.downloadedBytes?.let { it > 0L } == true) transferStarted.complete(Unit)
            }, false)
        }
        awaitReal(transferStarted, "the transfer never started")
        assertEquals(listOf("$MODEL_NAME.part"), partialFiles(VERSION_1), "precondition: a partial file is there")

        install.cancelAndJoin()

        assertEquals(emptyList<String>(), partialFiles(VERSION_1))
        assertNull(store.activeVersion(MODEL_ID))
        assertEquals(emptyList<String>(), filesLeftUnderModelRoot())
    }

    @Test
    fun `QA-BUG-0196 - a cancel on the last file also drops the files already installed`() = runTest {
        publishVersion(VERSION_1, modelBytes = MODEL_V1)
        server.throttle(VERSION_1, TOKENS_NAME, millisPerBlock = 5_000L)
        val store = newStore()
        val install = CoroutineScope(Dispatchers.IO).async {
            store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, null, false)
        }
        withContext(Dispatchers.Default) {
            withTimeout(20.seconds) { while (!fs.exists(versionDir(VERSION_1) / MODEL_NAME)) delay(20) }
        }

        install.cancelAndJoin()

        assertNull(store.activeVersion(MODEL_ID))
        assertNull(store.activeModelFiles(MODEL_ID, ::testFiles, ::isComplete))
        assertEquals(emptyList<String>(), filesLeftUnderModelRoot())
    }

    @Test
    fun `QA-BUG-0196 - a cancelled update leaves the working version whole`() = runTest {
        writeCompleteVersion(VERSION_1)
        markActive(VERSION_1)
        publishVersion(VERSION_2, modelBytes = MODEL_V2)
        server.throttle(VERSION_2, MODEL_NAME, millisPerBlock = 700L)
        val store = newStore()
        val transferStarted = CompletableDeferred<Unit>()
        val update = CoroutineScope(Dispatchers.IO).async {
            store.ensureModel(MODEL_ID, ::testFiles, ::isComplete, { progress ->
                if ((progress as? TtsPreparationProgress.Downloading)?.downloadedBytes?.let { it > 0L } == true) transferStarted.complete(Unit)
            }, true)
        }
        awaitReal(transferStarted, "the update never started")

        update.cancelAndJoin()

        assertEquals(VERSION_1, store.activeVersion(MODEL_ID))
        assertNotNull(store.activeModelFiles(MODEL_ID, ::testFiles, ::isComplete))
        assertFalse(fs.exists(versionDir(VERSION_2)), "the half-made new version is gone")
    }

    // endregion

    // region harness

    /** Real time, not the test scheduler's: the store and the mock host run on real threads. */
    private suspend fun realDelay(millis: Long) = withContext(Dispatchers.Default) { delay(millis) }

    private suspend fun awaitReal(started: CompletableDeferred<Unit>, message: String) {
        val done = withContext(Dispatchers.Default) {
            runCatching { withTimeout(20.seconds) { started.await() } }.isSuccess
        }
        assertTrue(done, message)
    }

    private fun filesLeftUnderModelRoot(): List<String> =
        if (!fs.exists(modelRoot())) {
            emptyList()
        } else {
            fs.listRecursively(modelRoot())
                .filter { child -> fs.metadataOrNull(child)?.isRegularFile == true }
                .map { child -> child.relativeTo(modelRoot()).toString() }
                .sorted()
                .toList()
        }

    private fun writeText(path: Path, text: String) {
        fs.write(path) { writeUtf8(text) }
    }

    /** A file of [size] bytes that takes no disk space, for the real packs' size rules. */
    private fun writeSparse(path: Path, size: Long) {
        fs.openReadWrite(path).use { handle -> handle.resize(size) }
    }

    private fun writeCompleteVersion(version: String) {
        val dir = versionDir(version)
        fs.createDirectories(dir)
        fs.write(dir / MODEL_NAME) { write(MODEL_V1) }
        fs.write(dir / TOKENS_NAME) { write(TOKENS) }
    }

    private fun markActive(version: String) {
        fs.createDirectories(modelRoot())
        writeText(modelRoot() / TtsModelStore.ACTIVE_MARKER_NAME, version)
    }

    private fun writePartial(version: String, name: String, ageMs: Long) {
        val dir = versionDir(version)
        fs.createDirectories(dir)
        val partial = dir / "$name.part"
        fs.write(partial) { write(MODEL_V1, 0, 1024) }
        assertTrue(partial.setLastModified(nowMs - ageMs))
    }

    /** A cached manifest for [version], last written a day and an hour ago. */
    private fun seedStaleCachedManifest(version: String) {
        val cacheFile = root / TtsModelStore.MODELS_DIR_NAME / "manifest.json"
        fs.createDirectories(cacheFile.parent!!)
        writeText(
            cacheFile,
            manifestBody(
                version = version,
                files = listOf(manifestFile(version, MODEL_NAME, MODEL_V1, null)),
            ),
        )
        assertTrue(cacheFile.setLastModified(nowMs - 25L * 60L * 60L * 1_000L))
    }

    internal class TestFiles(val dir: Path) {
        val model: Path get() = dir / MODEL_NAME
        val tokens: Path get() = dir / TOKENS_NAME
    }

    private fun testFiles(dir: Path): TestFiles = TestFiles(dir)

    private fun isComplete(files: TestFiles): Boolean =
        files.model.isNonEmptyFile() && files.tokens.isNonEmptyFile()

    private fun newStore(
        manifestUrl: String = server.manifestAddress,
        manifestFetchTimeoutMs: Long = TtsModelStore.MANIFEST_FETCH_TIMEOUT_MS,
        // As on Android, where an app may not make hard links: unchanged files are moved.
        hardLink: TtsHardLink = { _, _ -> false },
    ): TtsModelStore = TtsModelStore(
        rootDirectory = root,
        manifestUrl = manifestUrl,
        client = server.client,
        now = { nowMs },
        usableSpaceBytes = { PLENTY_OF_SPACE },
        analytics = analytics,
        hardLink = hardLink,
        logInfo = {},
        logWarning = { _, _ -> },
        manifestFetchTimeoutMs = manifestFetchTimeoutMs,
        extraPacks = listOf(TtsPackRules(MODEL_ID) { dir -> isComplete(testFiles(dir)) }),
    )

    private fun publishVersion(
        version: String,
        modelBytes: ByteArray,
        modelSha256: String? = null,
        zip: ByteArray? = null,
    ) {
        server.putAsset(version, MODEL_NAME, modelBytes)
        server.putAsset(version, TOKENS_NAME, TOKENS)
        zip?.let { bytes -> server.putAsset(version, ZIP_NAME, bytes) }
        server.manifestBody = manifestBody(
            version = version,
            files = listOfNotNull(
                manifestFile(version, MODEL_NAME, modelBytes, modelSha256),
                manifestFile(version, TOKENS_NAME, TOKENS, null),
                zip?.let { bytes -> manifestFile(version, ZIP_NAME, bytes, null, extractTo = "data") },
            ),
        )
    }

    private fun manifestFile(
        version: String,
        name: String,
        bytes: ByteArray,
        sha256Override: String?,
        extractTo: String? = null,
    ): String = """
        {"url":"${server.assetUrl(version, name)}","path":"$name",
        "size":${bytes.size},"sha256":"${sha256Override ?: TtsModelStoreServer.sha256(bytes)}"
        ${extractTo?.let { folder -> ""","extractTo":"$folder"""" } ?: ""}}
    """.trimIndent().replace("\n", "")

    /** A STORED (uncompressed) ZIP; a null body makes a directory entry. CRCs are left 0: the reader ignores them. */
    private fun storedZip(vararg entries: Pair<String, String?>): ByteArray {
        val out = okio.Buffer()
        val central = okio.Buffer()
        entries.forEach { (name, text) ->
            val data = text?.encodeToByteArray() ?: ByteArray(0)
            val nameBytes = name.encodeToByteArray()
            val offset = out.size.toInt()
            out.writeIntLe(0x04034b50).writeShortLe(20).writeShortLe(0).writeShortLe(0).writeIntLe(0).writeIntLe(0)
                .writeIntLe(data.size).writeIntLe(data.size).writeShortLe(nameBytes.size).writeShortLe(0)
                .write(nameBytes).write(data)
            central.writeIntLe(0x02014b50).writeShortLe(20).writeShortLe(20).writeShortLe(0).writeShortLe(0)
                .writeIntLe(0).writeIntLe(0).writeIntLe(data.size).writeIntLe(data.size)
                .writeShortLe(nameBytes.size).writeShortLe(0).writeShortLe(0).writeShortLe(0).writeShortLe(0)
                .writeIntLe(0).writeIntLe(offset).write(nameBytes)
        }
        val directoryOffset = out.size.toInt()
        val directorySize = central.size.toInt()
        out.writeAll(central)
        out.writeIntLe(0x06054b50).writeShortLe(0).writeShortLe(0).writeShortLe(entries.size).writeShortLe(entries.size)
            .writeIntLe(directorySize).writeIntLe(directoryOffset).writeShortLe(0)
        return out.readByteArray()
    }

    private fun manifestBody(version: String, files: List<String>): String =
        """{"schemaVersion":1,"models":[{"id":"$MODEL_ID","version":"$version",""" +
            """"files":[${files.joinToString(",")}]}]}"""

    private fun modelRoot(): Path = root / TtsModelStore.MODELS_DIR_NAME / MODEL_ID

    private fun versionDir(version: String): Path = modelRoot() / version

    private fun partialFiles(version: String): List<String> =
        fs.listOrNull(versionDir(version))
            ?.filter { child -> child.name.endsWith(".part") }
            ?.map { child -> child.name }
            ?.sorted()
            ?: emptyList()

    private fun resumeOffset(range: String?): Int {
        assertNotNull(range, "no Range header on the resumed attempt")
        return Regex("bytes=([0-9]+)-").find(range)?.groupValues?.get(1)?.toInt()
            ?: error("unparsable Range header: $range")
    }

    private fun assertBytes(expected: ByteArray, actual: Path) {
        assertTrue(fs.metadataOrNull(actual)?.isRegularFile == true, "${actual.name} is missing")
        assertTrue(
            expected.contentEquals(fs.read(actual) { readByteArray() }),
            "${actual.name} holds different bytes",
        )
    }

    // endregion

    companion object {
        private const val MODEL_ID = "testpack"
        private const val MODEL_NAME = "model.bin"
        private const val TOKENS_NAME = "tokens.txt"
        private const val ZIP_NAME = "data.zip"
        private const val VERSION_1 = "1.0.0"
        private const val VERSION_2 = "2.0.0"
        private const val VERSION_3 = "3.0.0"
        private const val OLD_VERSION = "0.9.0"
        private const val SIX_DAYS_MS = 6L * 24L * 60L * 60L * 1_000L
        private const val EIGHT_DAYS_MS = 8L * 24L * 60L * 60L * 1_000L
        private const val PLENTY_OF_SPACE = 8L * 1024L * 1024L * 1024L
        /** The owner's rule: about five seconds, with a second of slack for the machine. */
        private const val MANIFEST_WAIT_BUDGET_MS = 6_000L
        private const val WRONG_SHA256 =
            "0000000000000000000000000000000000000000000000000000000000000000"
        private const val GOOD_REDIRECT = "https://github.com/RetRo99/tts-models/releases/latest/download/redirected.json"
        private const val BAD_REDIRECT = "https://github.com/RetRo99/tts-models/releases/latest/download/elsewhere.json"
        private const val PLAIN_HTTP_REDIRECT = "https://github.com/RetRo99/tts-models/releases/latest/download/plain.json"

        private const val ARTUR_ENTRY = """{"id":"piper-sl-artur","version":"20261114-1","files":[{"url":"https://github.com/RetRo99/tts-models/releases/download/models-piper-sl-artur-20261114-1/piper-sl-artur-sl_SI-artur-medium.onnx","path":"sl_SI-artur-medium.onnx","size":63200492,"sha256":"9222ed93ef425524ad4be0b083369af8ea8db18455576a6016b154192f4ed38c"},{"url":"https://github.com/RetRo99/tts-models/releases/download/models-piper-sl-artur-20261114-1/piper-sl-artur-sl_SI-artur-medium.onnx.json","path":"sl_SI-artur-medium.onnx.json","size":4970,"sha256":"741283430f1fa2be5c61717c6f1fe795a7b9f537491927340dd12f90f3b3cc04"},{"url":"https://github.com/RetRo99/tts-models/releases/download/models-piper-sl-artur-20261114-1/piper-sl-artur-NOTICE.txt","path":"NOTICE.txt","size":1007,"sha256":"c7305a2ff1bd19440cfa38cf70b4d3461ff2336dac8da89267c79de6dbef66ab"}]}"""

        /** The phones' cached manifest: Kokoro (misaki) and Supertonic at the installed versions. */
        private const val OLD_MANIFEST =
            """{"schemaVersion":1,"models":[""" +
                """{"id":"kokoro-misaki","version":"1.1.0","files":[{"url":"https://github.com/RetRo99/tts-models/releases/download/kokoro-1.1.0/model.int8.onnx","path":"model.int8.onnx","size":2000,"sha256":"1111111111111111111111111111111111111111111111111111111111111111"}]},""" +
                """{"id":"supertonic","version":"3.0.0","files":[{"url":"https://github.com/RetRo99/tts-models/releases/download/supertonic-3.0.0/vocoder.int8.onnx","path":"vocoder.int8.onnx","size":3000,"sha256":"2222222222222222222222222222222222222222222222222222222222222222"}]}]}"""

        private val MODEL_V1 = ByteArray(96 * 1024) { index -> (index % 251).toByte() }
        private val MODEL_V2 = ByteArray(96 * 1024) { index -> (index % 241).toByte() }
        private val TOKENS = "a b c\n".encodeToByteArray()
    }
}
