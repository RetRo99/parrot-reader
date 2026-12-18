package com.retro99.reader.ui.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import java.io.File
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
    val cores = cpuRoot.listFiles { f -> f.isDirectory && f.name.matches(Regex("cpu\\d+")) }.orEmpty()
    fun all(file: String): List<Int>? = cores.map { core ->
        runCatching { File(core, file).readText().trim().toInt() }.getOrNull()?.takeIf { it > 0 } ?: return null
    }.takeIf { it.isNotEmpty() }
    val (values, source) = all("cpu_capacity")?.let { it to "cpu_capacity" }
        ?: all("cpufreq/cpuinfo_max_freq")?.let { it to "cpuinfo_max_freq" }
        ?: return OrtThreads(processors.coerceIn(2, 4), "processors", processors)
    return OrtThreads(minOf(intraOpThreads(values), processors).coerceIn(2, 4), source, values.size)
}

/** [ortThreads] for this phone, read once off the main thread when the first session opens. */
val deviceIntraOpThreads: Int by lazy {
    val chosen = ortThreads(File("/sys/devices/system/cpu"), Runtime.getRuntime().availableProcessors())
    Log.i("OnnxSession", "ONNX threads ${chosen.threads} (${chosen.source}, ${chosen.cores} cores)")
    chosen.threads
}

/** onnxruntime's Java API (onnxruntime-android in the app, the desktop jar in host tests). */
private class OrtOnnxSession(modelPath: String, numThreads: Int) : OnnxSession {
    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(numThreads)
        environment.createSession(modelPath, options)
    }
    private val inputNames = session.inputNames.toList()

    override val metadata: Map<String, String> = session.metadata.customMetadata

    private val runLock = Any()
    private var running: OrtSession.RunOptions? = null

    override fun terminate() = synchronized(runLock) { running?.setTerminate(true) ?: Unit }

    override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats {
        val tensors = inputs.map { input ->
            when (input) {
                is OnnxTensorData.Floats -> OnnxTensor.createTensor(environment, FloatBuffer.wrap(input.data), input.shape)
                is OnnxTensorData.Longs -> OnnxTensor.createTensor(environment, LongBuffer.wrap(input.data), input.shape)
            }
        }
        val options = OrtSession.RunOptions()
        synchronized(runLock) { running = options }
        try {
            session.run(inputNames.zip(tensors).toMap(), options).use { result ->
                val output = result.get(0) as OnnxTensor
                val buffer = output.floatBuffer
                return OnnxTensorData.Floats(FloatArray(buffer.remaining()).also(buffer::get), output.info.shape)
            }
        } finally {
            synchronized(runLock) { running = null }
            options.close()
            tensors.forEach(OnnxTensor::close)
        }
    }

    override fun close() = session.close()
}

internal actual fun nfkd(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD)
