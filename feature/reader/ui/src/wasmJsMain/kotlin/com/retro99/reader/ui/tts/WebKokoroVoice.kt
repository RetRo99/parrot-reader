@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import co.touchlab.kermit.Logger
import com.retro99.g2p.KokoroG2p
import com.retro99.g2p.KokoroTokens
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import kotlinx.coroutines.await
import okio.FileSystem
import okio.Path.Companion.toPath
import org.koin.core.annotation.Single

// globalThis.parrotVoices.kokoro (voice-pack.mjs): the model on onnxruntime-web.
private fun jsOpen(): Promise<JsAny?> = js("globalThis.parrotVoices.kokoro.open()")
private fun jsClose(): Promise<JsAny?> = js("globalThis.parrotVoices.kokoro.close()")
// Copied out of the Wasm memory at once (slice), so the scoped memory may go when this returns.
private fun jsRun(memory: JsAny, ids: Int, idCount: Int, style: Int, styleCount: Int, speed: Double): Promise<JsAny?> = js(
    """globalThis.parrotVoices.kokoro.run(
        new Int32Array(new Uint8Array(memory.buffer, ids, idCount * 4).slice().buffer),
        new Float32Array(new Uint8Array(memory.buffer, style, styleCount * 4).slice().buffer), speed)""",
)

/**
 * Kokoro on web, downloaded on demand (docs/web-voices-plan.md, part 2): its [WebVoicePack], run
 * with the shared [KokoroOnnx] front end and pipeline on onnxruntime-web (its own worker). One
 * sentence at a time; the audio comes back as a WAV address for the speech glue.
 */
@Single
class WebKokoroVoice : WebNeuralVoice {
    override val name = "kokoro"
    val voices: List<TtsVoice> get() = KOKORO_VOICES
    private var engine: KokoroOnnx? = null
    private val pack = WebVoicePack(TtsModelStore.KOKORO_MANIFEST_ID)

    override suspend fun offer(): WebVoiceOffer? = pack.offer()

    override suspend fun isDownloaded(): Boolean = pack.isDownloaded()

    // Not while a load, close or delete is queued: it may be about to let this engine go.
    override val isLoaded: Boolean get() = engine != null && webNeuralModel.isSettled

    override suspend fun download(onProgress: (TtsPreparationProgress) -> Unit): WebVoiceDownload = pack.download(onProgress)

    override suspend fun sizeBytes(): Long? = pack.sizeBytes()

    override suspend fun remove(): Long {
        pack.cancel()
        return webNeuralModel.remove(sessions) { pack.remove() }
    }

    private val sessions = object : OneNeuralModel.Engine {
        override suspend fun close() {
            engine = null
            closeQuietly(::jsClose)
            // The front end's copies in the page's memory go too.
            runCatching { systemFileSystem.deleteRecursively(DIR) }
        }
    }

    override suspend fun load(): Boolean = webNeuralModel.load(sessions) {
        if (engine != null) return@load true
        try {
            val fs = systemFileSystem
            fs.createDirectories(DIR)
            for (name in KOKORO_FRONT_END_FILES) {
                val bytes = pack.read(name) ?: return@load false
                fs.write(DIR / name) { write(bytes) }
            }
            val voicesBin = pack.read("voices.bin") ?: return@load false
            val tokens = pack.read("tokens.txt")?.decodeToString() ?: return@load false
            jsOpen().await<JsAny?>()
            val session = WebOnnxSession(
                mapOf(
                    "sample_rate" to "${KokoroOnnx.DEFAULT_SAMPLE_RATE}",
                    // shortcut: onnxruntime-web does not read a model's custom metadata; Kokoro v1.0's
                    // speakers are what voices.bin holds. Read it from the model if a pack changes that.
                    "n_speakers" to "${voicesBin.size / 4 / (KokoroOnnx.MAX_TOKENS * KokoroOnnx.STYLE_WIDTH)}",
                    "style_dim" to "${KokoroOnnx.MAX_TOKENS},1,${KokoroOnnx.STYLE_WIDTH}",
                ),
            )
            engine = KokoroOnnx(session, voicesBin, KokoroTokens(tokens)) { british -> KokoroG2p.load(DIR, british, fs = fs) }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LOG.e(error) { "Kokoro failed to load" }
            false
        }
    }

    override suspend fun synthesize(text: String, voiceId: String?, rate: Float, language: String?): String? = webNeuralModel.sentence {
        val kokoro = engine ?: return@sentence null
        try {
            val samples = kokoro.generateAsync(
                text = text,
                speakerId = parseKokoroSpeakerId(voiceId),
                speed = rate.coerceIn(TtsSpeechRate.MIN, TtsSpeechRate.MAX),
                british = isBritishKokoroVoice(voiceId),
                run = ::runOnWeb,
            )
            webWavUrl(samples, kokoro.sampleRate, DIR / "sentence.wav")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LOG.e(error) { "Kokoro failed on a sentence" }
            null
        }
    }

    private suspend fun runOnWeb(inputs: List<OnnxTensorData>): FloatArray {
        val ids = (inputs[0] as OnnxTensorData.Longs).data
        val style = (inputs[1] as OnnxTensorData.Floats).data
        val speed = (inputs[2] as OnnxTensorData.Floats).data.single()
        val running = withScopedMemoryAllocator { allocator ->
            val idsAt = allocator.allocate(ids.size * 4)
            ids.forEachIndexed { i, id -> (idsAt + i * 4).storeInt(id.toInt()) }
            val styleAt = allocator.allocate(style.size * 4)
            style.forEachIndexed { i, value -> (styleAt + i * 4).storeInt(value.toRawBits()) }
            jsRun(wasmMemory, idsAt.address.toInt(), ids.size, styleAt.address.toInt(), style.size, speed.toDouble())
        }
        val out = running.await<JsAny?>() ?: error("Kokoro gave no audio")
        return webFloats(out).also { samples ->
            if (samples.isNotEmpty()) check(isPlayableAudio(samples)) { "Kokoro gave NaN or silence" } // a WAV would hide it: the sentence fails instead
        }
    }

    /** The browser's model session as the shared pipeline sees it: only its metadata; it runs through [runOnWeb]. */
    private class WebOnnxSession(override val metadata: Map<String, String>) : OnnxSession {
        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats =
            throw UnsupportedOperationException("the browser's model runs asynchronously (KokoroOnnx.generateAsync)")

        override fun close() = Unit
    }

    private companion object {
        val LOG = Logger.withTag("WebKokoroVoice")
        // The front end's files, in the page's memory (BrowserFileSystem) while it loads them.
        val DIR = "/kokoro-web".toPath()
    }
}
