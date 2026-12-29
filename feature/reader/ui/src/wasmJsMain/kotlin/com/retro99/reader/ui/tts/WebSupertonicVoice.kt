@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import kotlinx.coroutines.await
import org.koin.core.annotation.Single

// globalThis.parrotVoices.supertonic (voice-pack.mjs): the four models on onnxruntime-web.
private fun jsOpen(): Promise<JsAny?> = js("globalThis.parrotVoices.supertonic.open()")
private fun jsClose(): Promise<JsAny?> = js("globalThis.parrotVoices.supertonic.close()")
private fun jsRun(model: String, inputs: JsAny): Promise<JsAny?> = js("globalThis.parrotVoices.supertonic.run(model, inputs, true)")
private fun jsRenderer(): Promise<JsAny?> = js("globalThis.parrotVoices.supertonic.renderer?.() ?? Promise.resolve(null)")
private fun jsBegin(renderer: JsAny, inputs: JsAny): Promise<JsAny?> = js("renderer.begin(inputs)")
private fun jsStep(renderer: JsAny): Promise<JsAny?> = js("renderer.step()")
private fun jsVocode(renderer: JsAny): Promise<JsAny?> = js("renderer.vocode()")
private fun jsDiscard(renderer: JsAny) { js("renderer.discard()") }
private fun jsInputs(): JsAny = js("[]")
// Copied out of the Wasm memory at once (slice), so the scoped memory may go when these return.
private fun jsAddFloats(inputs: JsAny, memory: JsAny, at: Int, count: Int, dims: String) {
    js("inputs.push({ kind: 'float32', data: new Float32Array(new Uint8Array(memory.buffer, at, count * 4).slice().buffer), dims: dims.split(',').map(Number) })")
}
private fun jsAddLongs(inputs: JsAny, memory: JsAny, at: Int, count: Int, dims: String) {
    js("inputs.push({ kind: 'int64', data: BigInt64Array.from(new Int32Array(new Uint8Array(memory.buffer, at, count * 4).slice().buffer), BigInt), dims: dims.split(',').map(Number) })")
}
private fun jsOutData(out: JsAny): JsAny = js("out.data")
private fun jsOutDims(out: JsAny): String = js("out.dims.join(',')")

/**
 * Supertonic on web, downloaded on demand after its terms (docs/web-supertonic-plan.md): its
 * [WebVoicePack], run with the shared [SupertonicOnnx] pipeline on onnxruntime-web, in the same
 * worker as Kokoro. One sentence at a time; the audio comes back as a WAV address.
 */
@Single
class WebSupertonicVoice : WebNeuralVoice {
    override val name = "supertonic"
    val voices: List<TtsVoice> get() = SUPERTONIC_VOICES
    private var engine: SupertonicOnnx? = null
    private val pack = WebVoicePack(TtsModelStore.SUPERTONIC_MODEL_ID, isSupertonic = true)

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

    // Always closes in JS: a load cancelled at jsOpen leaves no engine, but its sessions may be opening.
    private val sessions = object : OneNeuralModel.Engine {
        override suspend fun close() {
            engine = null
            closeQuietly(::jsClose)
        }
    }

    override suspend fun load(): Boolean = webNeuralModel.load(sessions) {
        if (engine != null) return@load true
        try {
            val ttsJson = pack.read("tts.json")?.decodeToString() ?: return@load false
            val indexer = pack.read("unicode_indexer.bin") ?: return@load false
            val voices = pack.read("voice.bin") ?: return@load false
            jsOpen().await<JsAny?>()
            engine = SupertonicOnnx(
                durationPredictor = WebModel("duration_predictor"),
                textEncoder = WebModel("text_encoder"),
                vectorEstimator = WebModel("vector_estimator"),
                vocoder = WebModel("vocoder"),
                ttsJson = ttsJson,
                unicodeIndexer = indexer,
                voiceStyle = voices,
            )
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LOG.e(error) { "Supertonic failed to load" }
            false
        }
    }

    override var lastSpeechMs: Long? = null
        private set

    override suspend fun synthesize(text: String, voiceId: String?, rate: Float, language: String?): String? = webNeuralModel.sentence {
        val supertonic = engine ?: return@sentence null
        try {
            val samples = supertonic.generateAsync(
                text = text,
                speakerId = voiceId?.substringAfter(':', "")?.toIntOrNull() ?: 0,
                speed = TtsSpeechRate.synthesisRate(voiceId, rate),
                steps = SUPERTONIC_GENERATION_STEPS,
                language = supertonicLanguage(language),
                render = ::renderOnWeb,
                run = ::runOnWeb,
            )
            lastSpeechMs = samples.size * 1000L / supertonic.sampleRate
            webWavUrl(samples, supertonic.sampleRate)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LOG.e(error) { "Supertonic failed on a sentence" }
            null
        }
    }

    private suspend fun runOnWeb(session: OnnxSession, inputs: List<OnnxTensorData>): OnnxTensorData.Floats =
        readOutput(jsRun((session as WebModel).name, marshalInputs(inputs)))

    private suspend fun renderOnWeb(initial: List<OnnxTensorData.Floats>, steps: Int): OnnxTensorData.Floats? {
        if (steps <= 0) return null
        val renderer = jsRenderer().await<JsAny?>() ?: return null
        try {
            jsBegin(renderer, marshalInputs(initial)).await<JsAny?>()
            repeat(steps - 1) { jsStep(renderer).await<JsAny?>() }
            return readOutput(jsVocode(renderer))
        } catch (error: Throwable) {
            jsDiscard(renderer)
            throw error
        }
    }

    private suspend fun readOutput(pending: Promise<JsAny?>): OnnxTensorData.Floats {
        val out = pending.await<JsAny?>() ?: error("Supertonic gave no output")
        return OnnxTensorData.Floats(webFloats(jsOutData(out)), jsOutDims(out).split(',').map { it.toLong() }.toLongArray())
    }

    private fun marshalInputs(inputs: List<OnnxTensorData>): JsAny {
        val list = jsInputs()
        withScopedMemoryAllocator { allocator ->
            for (input in inputs) {
                val dims = input.shape.joinToString(",")
                when (input) {
                    is OnnxTensorData.Floats -> {
                        val at = allocator.allocate(input.data.size * 4)
                        input.data.forEachIndexed { i, value -> (at + i * 4).storeInt(value.toRawBits()) }
                        jsAddFloats(list, wasmMemory, at.address.toInt(), input.data.size, dims)
                    }
                    is OnnxTensorData.Longs -> {
                        val at = allocator.allocate(input.data.size * 4)
                        input.data.forEachIndexed { i, value -> (at + i * 4).storeInt(value.toInt()) }
                        jsAddLongs(list, wasmMemory, at.address.toInt(), input.data.size, dims)
                    }
                }
            }
        }
        return list
    }

    /** One of the browser's models as the shared pipeline sees it; it runs through [runOnWeb]. */
    private class WebModel(val name: String) : OnnxSession {
        override val metadata: Map<String, String> = emptyMap()

        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats =
            throw UnsupportedOperationException("the browser's model runs asynchronously (SupertonicOnnx.generateAsync)")

        override fun close() = Unit
    }

    private companion object {
        val LOG = Logger.withTag("WebSupertonicVoice")
    }
}
