package com.retro99.reader.ui.tts

import com.retro99.onboarding.domain.SetupVoiceConfig
import co.touchlab.kermit.Logger
import com.retro99.analytics.api.Analytics
import com.retro99.reader.ui.navigator.VoicePackSource
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.plugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.takeFrom
import io.ktor.utils.io.InternalAPI
import okio.IOException
import okio.Path
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock

data class KokoroModelFiles(
    val model: Path,
    val voices: Path,
    val tokens: Path,
    /** The pack folder; it also holds the front end's data, [KOKORO_FRONT_END_FILES]. */
    val directory: Path,
)

/** What lib/g2p's `KokoroG2p.load` reads from the pack (tools/g2p/fetch_data.py makes them). */
internal val KOKORO_FRONT_END_FILES = listOf(
    "lexicon-us-en.txt", "lexicon-gb-en.txt", "misaki-us-extra.tsv", "misaki-gb-extra.tsv",
    "cmudict.dict", "g2p_en.bin",
)

data class SupertonicModelFiles(
    val durationPredictor: Path,
    val textEncoder: Path,
    val vectorEstimator: Path,
    val vocoder: Path,
    val ttsJson: Path,
    val unicodeIndexer: Path,
    val voiceStyle: Path,
)

/** Piper's voice: the ONNX model and its json (the phoneme-to-id map and the sample rate). */
data class PiperModelFiles(val model: Path, val voiceJson: Path)

/**
 * Downloads TTS model assets described by [TtsModelManifest].
 *
 * Each model version installs into its own directory (`<modelId>/<version>/`) and a
 * `.active` marker records which version the engines load from. Updates download
 * side-by-side and the marker only moves once every file is verified, so a failed
 * update never leaves the previous, working version unusable. The previous version is
 * kept until the next update succeeds (unchanged files are hard-linked, so keeping it
 * costs almost no extra space).
 *
 * All of that logic lives in [TtsModelStore]; this class only gives it the platform's
 * values: the root folder and free space ([TtsModelDirectory]), the manifest address, the
 * trusted HTTP client, the clock and the log.
 */
@Single
class TtsModelManager(
    private val directory: TtsModelDirectory,
    private val cacheDirectory: TtsCacheDirectory,
    @Provided private val analytics: Analytics,
) : VoicePackSource {

    internal val store: TtsModelStore by lazy {
        val localHost = debugPackHost
        val client = HttpClient {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
                socketTimeoutMillis = READ_TIMEOUT_MS
            }
        }
        TtsModelStore(
            rootDirectory = directory.path,
            manifestUrl = localHost?.let { host -> "${host}manifest.json" } ?: MANIFEST_URL,
            client = if (localHost == null) client.followingOnlyTrustedRedirects() else client,
            trustedUrlPrefix = localHost ?: TtsModelManifestValidator.TRUSTED_URL_PREFIX,
            now = { Clock.System.now().toEpochMilliseconds() },
            usableSpaceBytes = directory::availableBytes,
            analytics = analytics,
            hardLink = directory::hardLink,
            logInfo = { message -> Logger.i(tag = TAG) { message } },
            logWarning = { message, error -> Logger.w(error, tag = TAG) { message } },
        )
    }
    /** Free bytes where packs are stored. */
    fun availableBytes(): Long = directory.availableBytes()

    fun isKokoroModelDownloaded(): Boolean = store.isKokoroModelDownloaded()

    fun isSupertonicModelDownloaded(): Boolean = store.isSupertonicModelDownloaded()

    fun kokoroDownloadSizeBytes(): Long? = store.kokoroDownloadSizeBytes()

    /** Setup's remote voice choice from the cached manifest; null when the manifest names none. */
    fun setupVoiceConfig(): SetupVoiceConfig? =
        store.cachedManifest()?.setupVoices?.let { SetupVoiceConfig(it.recommended, it.shortlist) }

    fun supertonicDownloadSizeBytes(): Long? = store.supertonicDownloadSizeBytes()

    fun kokoroUpdateSizeBytes(): Long? = store.kokoroUpdateSizeBytes()

    fun supertonicUpdateSizeBytes(): Long? = store.supertonicUpdateSizeBytes()

    fun activeKokoroVersion(): String? = store.activeKokoroVersion()

    fun activeSupertonicVersion(): String? = store.activeSupertonicVersion()

    fun isPiperArturModelDownloaded(): Boolean = store.isPiperArturModelDownloaded()

    fun piperArturDownloadSizeBytes(): Long? = store.piperArturDownloadSizeBytes()

    fun piperArturUpdateSizeBytes(): Long? = store.piperArturUpdateSizeBytes()

    fun activePiperArturVersion(): String? = store.activePiperArturVersion()

    fun isPiperArturUpdateAvailable(): Boolean = store.isPiperArturUpdateAvailable()

    suspend fun deletePiperArturModel(): Boolean =
        store.deleteModel(TtsModelStore.PIPER_ARTUR_MODEL_ID) { emptyList() }

    suspend fun ensurePiperArturModel(
        onProgress: ((TtsPreparationProgress) -> Unit)? = null,
        updateToLatest: Boolean = false,
    ): PiperModelFiles? = store.ensurePiperArturModel(onProgress, updateToLatest)

    fun piperArturModelFilesIfPresent(): PiperModelFiles? = store.piperArturModelFilesIfPresent()

    fun isKokoroUpdateAvailable(): Boolean = store.isKokoroUpdateAvailable()

    fun isSupertonicUpdateAvailable(): Boolean = store.isSupertonicUpdateAvailable()

    override suspend fun refreshManifestIfStale() = store.refreshManifestIfStale()

    suspend fun deleteKokoroModel(): Boolean =
        store.deleteModel(TtsModelStore.KOKORO_MODEL_ID, ::kokoroLegacyPaths)

    suspend fun deleteSupertonicModel(): Boolean =
        store.deleteModel(TtsModelStore.SUPERTONIC_MODEL_ID, ::supertonicLegacyPaths)

    suspend fun ensureKokoroModel(
        onProgress: ((TtsPreparationProgress) -> Unit)? = null,
        updateToLatest: Boolean = false,
    ): KokoroModelFiles? = store.ensureKokoroModel(onProgress, updateToLatest)

    suspend fun ensureSupertonicModel(
        onProgress: ((TtsPreparationProgress) -> Unit)? = null,
        updateToLatest: Boolean = false,
    ): SupertonicModelFiles? = store.ensureSupertonicModel(onProgress, updateToLatest)

    fun kokoroModelFilesIfPresent(): KokoroModelFiles? = store.kokoroModelFilesIfPresent()

    fun supertonicModelFilesIfPresent(): SupertonicModelFiles? =
        store.supertonicModelFilesIfPresent()

    private fun kokoroLegacyPaths(): List<Path> = listOf(
        directory.path / "tts-models/kokoro-int8-en-v0_19",
        directory.path / "tts-models/kokoro-int8-en-v0_19.staging",
        cacheDirectory.path / "kokoro-int8-en-v0_19.tar.bz2",
        cacheDirectory.path / "kokoro-int8-en-v0_19.tar.bz2.part",
    )

    private fun supertonicLegacyPaths(): List<Path> = listOf(
        directory.path / "tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11",
        directory.path / "tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.staging",
        cacheDirectory.path / "sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
        cacheDirectory.path / "sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2.part",
    )

    companion object {
        const val MANIFEST_URL =
            "https://github.com/RetRo99/tts-models/releases/latest/download/manifest.json"

        /**
         * Debug builds only: iOSApp.swift's DEBUG block sets it from `-ParrotPackHost` before any
         * pack is touched, so the simulator self-test downloads from this Mac (`<host>manifest.json`,
         * assets at `<host><tag>/<asset>`) instead of the GitHub release. Only a loopback
         * `http://localhost:<port>/` or `http://127.0.0.1:<port>/` is taken; anything else is ignored.
         */
        var debugPackHost: String? = null
            set(value) {
                field = value?.takeIf { host -> LOOPBACK_HOST.matches(host) }
            }

        private val LOOPBACK_HOST = Regex("^http://(localhost|127\\.0\\.0\\.1):[0-9]{1,5}/$")
        private const val TAG = "TtsModelManager"
        private const val CONNECT_TIMEOUT_MS = 30_000L
        private const val READ_TIMEOUT_MS = 60_000L
    }
}

/**
 * The free bytes a pack download of [packBytes] needs (the pack and the store's 64 MB headroom),
 * or null when [availableBytes] is enough or the size is unknown.
 */
internal fun freeBytesNeededFor(packBytes: Long?, availableBytes: Long): Long? =
    packBytes?.plus(TtsModelStore.DISK_MARGIN_BYTES)?.takeIf { needed -> availableBytes < needed }

private val HTTP_REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
private const val MAX_REDIRECTS = 5

/**
 * Follows redirects by hand so every hop must be https on a GitHub host; automatic
 * following would let a redirect hand us any server's bytes. The client must be built
 * with `followRedirects = false`. Each hop keeps the request's execution context, as ktor's own
 * redirect plugin does (hence the internal API).
 */
@OptIn(InternalAPI::class)
internal fun HttpClient.followingOnlyTrustedRedirects(
    isTrustedHost: (String) -> Boolean = TtsModelManifestValidator::isTrustedRedirectHost,
): HttpClient = apply {
    plugin(HttpSend).intercept { request ->
        var current = request
        repeat(MAX_REDIRECTS + 1) {
            val hop = current.url
            if (hop.protocol != URLProtocol.HTTPS || !isTrustedHost(hop.host)) {
                throw IOException("Untrusted download location: ${hop.host}")
            }
            val call = execute(current)
            if (call.response.status.value !in HTTP_REDIRECT_CODES) return@intercept call
            val location = call.response.headers[HttpHeaders.Location] ?: return@intercept call
            current = HttpRequestBuilder().takeFromWithExecutionContext(current).apply {
                url.parameters.clear()
                url.takeFrom(location)
            }
        }
        throw IOException("Too many redirects for ${request.url.buildString()}")
    }
}
