package com.retro99.reader.ui.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer

actual fun openOnnxSession(modelPath: String, numThreads: Int): OnnxSession =
    OrtOnnxSession(modelPath, numThreads)

/**
 * Intra-op threads for this phone's CPU layout ([capacities]: one per core, 0 when unknown):
 * one per big core (at least half the fastest core), 2 to 4. A thread on a little core holds
 * every step up: on the Fold 3, 6 threads on 4 big cores took 1.40x real time, 4 took 1.04x.
 * 4 was never clearly beaten on the Fold or the Lenovo (one run per setting there); on the S24
 * heat moved results more than the thread count, and one cool 2-thread run beat every 4-thread
 * run. The 2-big-core case (2 threads where the old rule gave 4) is not measured on any phone
 * here: it follows from the Fold, and thread affinities do nothing on Android, so it cannot be
 * imitated (run readaloud-kokoro-speed bench, NOTES.md).
 */
internal fun intraOpThreads(capacities: List<Int>, processors: Int = capacities.size): Int {
    val fastest = capacities.maxOrNull() ?: 0
    if (fastest <= 0) return processors.coerceIn(2, 4)
    return capacities.count { it * 2 >= fastest }.coerceIn(2, 4)
}

/** Threads chosen by [ortThreads], what they came from, and how many cores were read. */
internal data class OrtThreads(val threads: Int, val source: String, val cores: Int)

/**
 * [intraOpThreads] from every cpuN directory under [cpuRoot] (offline and sparse numbers too),
 * all cores from one source: cpu_capacity when every core has it, else cpuinfo_max_freq when
 * every core has it, else [processors]. Never more than [processors] (the online CPUs).
 */
internal fun ortThreads(cpuRoot: File, processors: Int): OrtThreads {
    val (values, source) = coreCapacities(cpuRoot) ?: return OrtThreads(processors.coerceIn(2, 4), "processors", processors)
    return OrtThreads(minOf(intraOpThreads(values), processors).coerceIn(2, 4), source, values.size)
}

/** Every core's capacity (cpu_capacity, else cpuinfo_max_freq) and which file it came from; null when a core lacks both. */
private fun coreCapacities(cpuRoot: File): Pair<List<Int>, String>? {
    val cores = cpuRoot.listFiles { f -> f.isDirectory && f.name.matches(Regex("cpu\\d+")) }.orEmpty()
    fun all(file: String): List<Int>? = cores.map { core ->
        runCatching { File(core, file).readText().trim().toInt() }.getOrNull()?.takeIf { it > 0 } ?: return null
    }.takeIf { it.isNotEmpty() }
    return all("cpu_capacity")?.let { it to "cpu_capacity" } ?: all("cpufreq/cpuinfo_max_freq")?.let { it to "cpuinfo_max_freq" }
}

/** [ortThreads] for this phone, read once off the main thread when the first session opens. */
val deviceIntraOpThreads: Int by lazy {
    val chosen = ortThreads(File("/sys/devices/system/cpu"), Runtime.getRuntime().availableProcessors())
    Log.i("OnnxSession", "ONNX threads ${chosen.threads} (${chosen.source}, ${chosen.cores} cores)")
    chosen.threads
}

/**
 * Voice workers spin-wait only with a spare fast core: with none, a spinning thread holds a core its sibling needs
 * (Fold 3, 4 threads on 4 fast cores: 14 s against 7.4 s for one sentence, same PCM, QA-BUG-2970), while on the S24
 * (6 fast cores) spinning off was 9 percent slower (QA-BUG-2972). Unknown layout: spin, as before.
 */
internal fun voiceWorkersSpin(capacities: List<Int>, threads: Int): Boolean {
    val fastest = capacities.maxOrNull() ?: 0
    if (fastest <= 0) return true
    return capacities.count { it * 2 >= fastest } > threads
}

/** [voiceWorkersSpin] for the capacities [ortThreads] reads under [cpuRoot]; spin when they cannot be read. */
internal fun ortVoiceSpins(cpuRoot: File, threads: Int): Boolean =
    coreCapacities(cpuRoot)?.let { voiceWorkersSpin(it.first, threads) } ?: true

/** [ortVoiceSpins] for this phone, read once. */
val deviceVoiceSpins: (threads: Int) -> Boolean = { threads -> ortVoiceSpins(File("/sys/devices/system/cpu"), threads) }

internal fun OrtSession.SessionOptions.configureVoiceThreads(numThreads: Int, spins: Boolean = true) {
    setIntraOpNumThreads(numThreads)
    if (!spins) addConfigEntry("session.intra_op.allow_spinning", "0")
    // Keep spinning within inference so threads wake quickly for each operator.
    addConfigEntry("session.force_spinning_stop", "1")
}

/** onnxruntime's Java API (onnxruntime-android in the app, the desktop jar in host tests). */
private class OrtOnnxSession(modelPath: String, numThreads: Int) : OnnxSession {
    private val environment = OrtEnvironment.getEnvironment()
    private val modelName = File(modelPath).name.substringBefore('.')
    private val session: OrtSession = OrtSession.SessionOptions().use { options ->
        val spins = deviceVoiceSpins(numThreads)
        // runCatching: host tests open this class with android.util.Log unmocked (QA-BUG-2971).
        runCatching { Log.i("OnnxSession", "voice workers spin=$spins threads=$numThreads") }
        options.configureVoiceThreads(numThreads, spins = spins)
        environment.createSession(modelPath, options)
    }
    private val inputNames = session.inputNames.toList()
    private val inputBuffers = OrtInputBuffers(inputNames.size)
    // The runtime reads the buffers in place until the result is closed.
    private val inputLock = Any()

    override val metadata: Map<String, String> = session.metadata.customMetadata

    private val runLock = Any()
    private var running: OrtSession.RunOptions? = null

    override fun terminate() = synchronized(runLock) { running?.setTerminate(true) ?: Unit }

    override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats = synchronized(inputLock) {
        val tensors = ArrayList<OnnxTensor>(inputs.size)
        val options = OrtSession.RunOptions()
        val enteredAt = System.nanoTime()
        var runStartedAt = enteredAt
        try {
            inputs.forEachIndexed { index, input ->
                tensors += when (input) {
                    is OnnxTensorData.Floats -> OnnxTensor.createTensor(
                        environment, inputBuffers.floats(index, input.data, input.stagingKey), input.shape,
                    )
                    is OnnxTensorData.Longs -> OnnxTensor.createTensor(environment, inputBuffers.longs(index, input.data), input.shape)
                }
            }
            synchronized(runLock) { running = options }
            runStartedAt = System.nanoTime()
            session.run(inputNames.zip(tensors).toMap(), options).use { result ->
                val output = result.get(0) as OnnxTensor
                val runMs = (System.nanoTime() - runStartedAt) / 1_000_000
                OnnxTensorData.Floats(output.floatBuffer.takeFloatArray(), output.info.shape).also {
                    // Debug stage timing for the synthesis-wait measurements (synth-wait-r1): one line per model call.
                    // runCatching: host tests run this class with android.util.Log unmocked.
                    runCatching {
                        Log.d(
                            "OrtRun",
                            "$modelName inMs=${(runStartedAt - enteredAt) / 1_000_000} runMs=$runMs " +
                                "outMs=${(System.nanoTime() - runStartedAt) / 1_000_000 - runMs}",
                        )
                    }
                }
            }
        } finally {
            synchronized(runLock) { running = null }
            options.close()
            tensors.forEach(OnnxTensor::close)
        }
    }

    override fun close() = synchronized(inputLock) {
        try {
            session.close()
        } finally {
            inputBuffers.clear()
        }
    }
}

/** ORT otherwise allocates a direct buffer for each heap input on every call. */
internal class OrtInputBuffers(inputCount: Int) {
    private val scratch = arrayOfNulls<ByteBuffer>(inputCount)
    private val floatKeys = arrayOfNulls<Any>(inputCount)
    private var freeBytes = MAX_BYTES

    fun floats(index: Int, data: FloatArray, stagingKey: Any? = null): FloatBuffer =
        buffer(index, data.size, Float.SIZE_BYTES)?.asFloatBuffer()?.apply {
            if (stagingKey != null && floatKeys[index] === stagingKey) {
                limit(data.size)
            } else {
                put(data)
                flip()
                floatKeys[index] = stagingKey
            }
        } ?: FloatBuffer.wrap(data)

    fun longs(index: Int, data: LongArray): LongBuffer =
        buffer(index, data.size, Long.SIZE_BYTES)?.asLongBuffer()?.apply {
            floatKeys[index] = null
            put(data)
            flip()
        } ?: LongBuffer.wrap(data)

    fun clear() {
        scratch.fill(null)
        floatKeys.fill(null)
        freeBytes = MAX_BYTES
    }

    private fun buffer(index: Int, count: Int, elementBytes: Int): ByteBuffer? {
        if (index >= scratch.size) return null
        val previous = scratch[index]
        val heldBytes = previous?.capacity() ?: 0
        val bytes = count.toLong() * elementBytes
        if (previous != null && bytes <= heldBytes) return previous
        if (bytes > freeBytes + heldBytes) return null
        return ByteBuffer.allocateDirect(bytes.toInt()).order(ByteOrder.nativeOrder()).also {
            scratch[index] = it
            floatKeys[index] = null
            freeBytes += heldBytes - it.capacity()
        }
    }

    private companion object {
        const val MAX_BYTES = 512 * 1024
    }
}

// ONNX Runtime owns the tensor, but getFloatBuffer() returns a private copy.
internal fun FloatBuffer.takeFloatArray(): FloatArray {
    if (hasArray() && arrayOffset() == 0 && position() == 0) {
        val samples = array()
        if (samples.size == remaining()) return samples
    }
    return FloatArray(remaining()).also(::get)
}

internal actual fun nfkd(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD)
