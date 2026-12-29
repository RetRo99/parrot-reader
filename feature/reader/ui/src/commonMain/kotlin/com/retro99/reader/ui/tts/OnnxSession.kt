package com.retro99.reader.ui.tts

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One loaded ONNX model, the only platform seam of the neural voices (Kokoro, Supertonic).
 * Android runs it on onnxruntime-android; iPhone gets its own actual later (R19).
 */
interface OnnxSession : AutoCloseable {

    /** The model's custom metadata (Kokoro keeps sample_rate, n_speakers and style_dim here). */
    val metadata: Map<String, String>

    /**
     * Runs the model and returns its first output. [inputs] are positional, in the model's
     * own input order, as sherpa-onnx passed them. The runtime treats them as read-only.
     */
    fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats

    /** Ends a [run] in progress on another thread (it then throws); nothing when none runs. */
    fun terminate() {}
}

/** A cancelled dispatcher handoff can discard a model after its native sessions have opened. */
internal suspend fun <T : AutoCloseable> openOnnxModel(
    dispatcher: CoroutineDispatcher,
    open: () -> T,
    warmUp: (T) -> Unit,
): T {
    var pending: T? = null
    try {
        return withContext(dispatcher) {
            val model = open().also { pending = it }
            ensureActive()
            warmUp(model)
            ensureActive()
            model
        }
    } catch (error: Throwable) {
        pending?.let { model ->
            withContext(NonCancellable) {
                withContext(dispatcher) {
                    runCatching { model.close() }.exceptionOrNull()?.let { cleanup ->
                        if (cleanup !== error) error.addSuppressed(cleanup)
                    }
                }
            }
        }
        throw error
    }
}

/**
 * Runs blocking model work on [context]. A cancelled caller terminates the run in progress
 * through [terminate] instead of waiting for it (C3: live preempts a preparation sentence),
 * and a run ended that way surfaces as the cancellation, never as a model error.
 */
internal suspend fun <T> runTerminable(context: CoroutineContext, terminate: () -> Unit, block: () -> T): T = coroutineScope {
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { terminate() }
    }
    try {
        withContext(context) { block() }
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        throw error
    } finally {
        watcher.cancel()
    }
}

sealed class OnnxTensorData(val shape: LongArray) {
    class Floats(
        val data: FloatArray,
        shape: LongArray,
        /** The runtime can reuse staged bytes when [data] will stay immutable. */
        reuseInput: Boolean = false,
    ) : OnnxTensorData(shape) {
        internal val stagingKey: Any? = if (reuseInput) Any() else null
    }

    class Longs(val data: LongArray, shape: LongArray) : OnnxTensorData(shape)
}

expect fun openOnnxSession(modelPath: String, numThreads: Int): OnnxSession
