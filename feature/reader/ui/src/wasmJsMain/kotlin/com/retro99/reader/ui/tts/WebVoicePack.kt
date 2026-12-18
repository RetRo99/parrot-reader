@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import co.touchlab.kermit.Logger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise
import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import kotlinx.coroutines.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okio.FileSystem
import okio.Path

// globalThis.parrotVoices (voice-pack.mjs): a pack in the browser's cache.
private fun jsHasVoices(): Boolean = js("!!globalThis.parrotVoices")
private fun jsPack(supertonic: Boolean): JsAny? = js("globalThis.parrotVoices && (supertonic ? globalThis.parrotVoices.supertonic : globalThis.parrotVoices)")
private fun jsManifest(pack: JsAny): Promise<JsAny?> = js("pack.manifest()")
private fun jsInstalled(pack: JsAny, entry: String): Promise<JsAny?> = js("pack.installed(entry)")
private fun jsDownload(pack: JsAny, entry: String, progress: (Double, Double) -> Unit): Promise<JsAny?> =
    js("pack.download(entry, progress)")
private fun jsCancel(pack: JsAny) { js("pack.cancel()") }
private fun jsRemove(pack: JsAny): Promise<JsAny?> = js("pack.remove()")
private fun jsRead(pack: JsAny, path: String): Promise<JsAny?> = js("pack.read(path)")
private fun jsLength(array: JsAny): Int = js("array.length")
private fun jsCopyBytesIn(memory: JsAny, bytes: JsAny, address: Int) { js("new Uint8Array(memory.buffer, address, bytes.length).set(bytes)") }
private fun jsCopyFloatsIn(memory: JsAny, floats: JsAny, address: Int) {
    js("new Uint8Array(memory.buffer, address, floats.length * 4).set(new Uint8Array(floats.buffer, floats.byteOffset, floats.length * 4))")
}
private fun jsWavUrl(memory: JsAny, address: Int, size: Int): String =
    js("globalThis.parrotVoices.kokoro.wavUrl(new Uint8Array(memory.buffer, address, size).slice())")
private fun jsRevoke(url: String) { js("globalThis.parrotVoices && globalThis.parrotVoices.kokoro.revoke(url)") }
private fun jsText(value: JsAny?): String? = js("typeof value === 'string' ? value : null")
private fun jsNumber(value: JsAny?): Double = js("Number(value)")

/** Lets go of a WAV address any web voice gave: the same for every pack. */
fun revokeWebAudioUrl(url: String) = jsRevoke(url)

/** Every web voice loads, closes and speaks through this: one model in the tab at a time. */
internal val webNeuralModel = OneNeuralModel()

/** The browser voice was chosen: whichever downloaded voice is loaded lets go of its model. */
suspend fun closeWebNeuralModel() = webNeuralModel.closeAny()

/** JavaScript's close, which never throws here; cancellation still goes through. */
internal suspend fun closeQuietly(close: () -> Promise<JsAny?>) {
    try {
        close().await<JsAny?>()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        // shortcut: a failed release leaves nothing the app can do; the sessions go with the tab.
    }
}

/** What the web can say about a voice's pack: its size, and whether it is kept here. */
class WebVoiceOffer(val sizeBytes: Long, val isDownloaded: Boolean)

/** How a download of a pack ended. */
enum class WebVoiceDownload { DONE, FAILED, NO_SPACE }

/** A downloaded voice on web, as read aloud sees it: Kokoro or Supertonic. */
interface WebNeuralVoice {
    /** For the speech log. */
    val name: String

    /** Loaded already: read aloud can use it at once. */
    val isLoaded: Boolean

    /** The pack as it stands, or null when the web cannot offer it (no manifest read, nothing kept). */
    suspend fun offer(): WebVoiceOffer?
    suspend fun isDownloaded(): Boolean

    /** Downloads what is missing of the pack; cancelled with the caller. */
    suspend fun download(onProgress: (TtsPreparationProgress) -> Unit): WebVoiceDownload

    /** The pack's size, for the not-enough-space line. */
    suspend fun sizeBytes(): Long?

    /** Deletes the pack and frees the engine; the bytes freed. Once begun it finishes. */
    suspend fun remove(): Long

    /** Loads the kept pack, after closing the other voice's engine (one tab holds one model). False when it cannot. */
    suspend fun load(): Boolean

    /** [text] read by [voiceId] at [rate] as the address of a WAV; null when the voice could not. */
    suspend fun synthesize(text: String, voiceId: String?, rate: Float, language: String?): String?

    /** Lets go of an address [synthesize] gave. */
    fun revoke(url: String) = revokeWebAudioUrl(url)
}

/**
 * One voice's pack on the web: the phones' pack from the web's mirror (Hugging Face), checked
 * against the manifest the app carries and kept in the browser's cache (voice-pack.mjs).
 */
internal class WebVoicePack(private val manifestId: String, private val isSupertonic: Boolean = false) {
    private var manifestEntry: TtsModelManifestEntry? = null

    private fun pack(): JsAny = jsPack(isSupertonic) ?: error("no voices on this page")

    suspend fun offer(): WebVoiceOffer? {
        if (!jsHasVoices()) return null
        val entry = entry() ?: return null
        installedBytes(entry)?.let { return WebVoiceOffer(it, isDownloaded = true) }
        return WebVoiceOffer(entry.totalBytes, isDownloaded = false)
    }

    suspend fun isDownloaded(): Boolean = jsHasVoices() && entry()?.let { installedBytes(it) } != null

    /** The kept pack's size when it is this app's manifest entry; a pack an older app kept is not (voice-pack.mjs). */
    private suspend fun installedBytes(entry: TtsModelManifestEntry): Long? =
        jsText(jsInstalled(pack(), Json.encodeToString(TtsModelManifestEntry.serializer(), entry)).await<JsAny?>())
            ?.let { Json.parseToJsonElement(it).jsonObject["bytes"]?.jsonPrimitive?.long }

    /** The phones' entry from the app's voice-manifest.json, refused as the phones refuse a bad one. */
    private suspend fun entry(): TtsModelManifestEntry? {
        manifestEntry?.let { return it }
        val text = jsText(jsManifest(pack()).await<JsAny?>()) ?: return null
        val entry = TtsModelManifest.parse(text)?.model(manifestId) ?: return null
        TtsModelManifestValidator.violation(entry)?.let { why ->
            LOG.w { "$manifestId manifest refused: $why" }
            return null
        }
        return entry.also { manifestEntry = it }
    }

    suspend fun download(onProgress: (TtsPreparationProgress) -> Unit): WebVoiceDownload {
        val entry = entry() ?: return WebVoiceDownload.FAILED
        val json = Json.encodeToString(TtsModelManifestEntry.serializer(), entry)
        val result = try {
            jsText(
                jsDownload(pack(), json) { done, total ->
                    onProgress(TtsPreparationProgress.Downloading(downloadedBytes = done.toLong(), totalBytes = total.toLong()))
                }.await<JsAny?>(),
            )
        } catch (cancelled: CancellationException) {
            cancel()
            throw cancelled
        }
        if (result != "ok") LOG.w { "$manifestId download: $result" }
        return when (result) {
            "ok" -> WebVoiceDownload.DONE
            "quota" -> WebVoiceDownload.NO_SPACE
            else -> WebVoiceDownload.FAILED
        }
    }

    fun cancel() { jsPack(isSupertonic)?.let(::jsCancel) }

    suspend fun sizeBytes(): Long? = entry()?.totalBytes

    /** Deletes the kept files; the bytes freed. */
    suspend fun remove(): Long = jsNumber(jsRemove(pack()).await<JsAny?>()).toLong()

    suspend fun read(path: String): ByteArray? {
        val bytes = jsRead(pack(), path).await<JsAny?>() ?: return null
        val size = jsLength(bytes)
        if (size == 0) return ByteArray(0)
        return withScopedMemoryAllocator { allocator ->
            val at: Pointer = allocator.allocate(size)
            jsCopyBytesIn(wasmMemory, bytes, at.address.toInt())
            ByteArray(size) { i -> (at + i).loadByte() }
        }
    }

    private companion object {
        val LOG = Logger.withTag("WebVoicePack")
    }
}

/** A model's samples (a Float32Array) out of JavaScript. */
internal fun webFloats(array: JsAny): FloatArray {
    val count = jsLength(array)
    if (count == 0) return FloatArray(0)
    return withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(count * 4)
        jsCopyFloatsIn(wasmMemory, array, at.address.toInt())
        FloatArray(count) { i -> Float.fromBits((at + i * 4).loadInt()) }
    }
}

/** [samples] as a 16-bit WAV in the browser's memory: its address, for the speech glue. [file] is the Wasm file system's scratch. */
internal fun webWavUrl(samples: FloatArray, sampleRate: Int, file: Path): String {
    val fs = systemFileSystem
    writePcm16Wav(file, samples, sampleRate, fs)
    val bytes = fs.read(file) { readByteArray() }
    fs.delete(file)
    return withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(bytes.size)
        for (i in bytes.indices) (at + i).storeByte(bytes[i])
        jsWavUrl(wasmMemory, at.address.toInt(), bytes.size)
    }
}
