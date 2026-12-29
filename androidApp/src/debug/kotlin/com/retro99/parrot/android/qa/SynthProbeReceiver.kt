package com.retro99.parrot.android.qa

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.retro99.g2p.KokoroG2p
import com.retro99.g2p.KokoroTokens
import com.retro99.reader.ui.tts.KokoroOnnx
import com.retro99.reader.ui.tts.OnnxSession
import com.retro99.reader.ui.tts.OnnxTensorData
import com.retro99.reader.ui.tts.SupertonicOnnx
import com.retro99.reader.ui.tts.TtsModelManager
import com.retro99.reader.ui.tts.deviceIntraOpThreads
import com.retro99.reader.ui.tts.openOnnxSession
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.log10
import kotlin.random.Random

/**
 * Debug builds only (synth-wait-r1): times one seeded Supertonic synthesis on the real Android ONNX path, with the session
 * settings a "load" call names. Log tag SynthProbe; each line carries SystemClock.elapsedRealtime (boot clock, as /proc/uptime).
 *
 *  load: `--es cmd load --es spec "threads=4;spin=0;prio=-4"`  keys: threads, prod=1 (production openOnnxSession),
 *        fstop (force_spinning_stop, default 1), spin (allow_spinning), dyn (dynamic_block_base), denorm, opt=ALL,
 *        mempat=0|1, xnn=1, prio (nice of the creating thread, so the pool inherits it), runprio (nice while generating)
 *  run:  `--es cmd run --es text s3 --ei reps 5 --ei gap 30000 --ei seed 42 [--ez base true] [--ez split true]`
 *  kokoro (synth-wait-r2): `--es cmd kload --es spec "threads=4;spin=0"` then `--es cmd krun --es text s3 --ei reps 4 --ei gap 30000 [--ei speaker 3]`
 *        (speaker 3 = Heart; needs the Kokoro pack on disk; logs RUN_END with genMs, samples, sha and maxAbs; the PCM is not compared)
 *  pin:  `--es cmd pin --es mask f0` (hex cpu mask for every thread of the process, after load)
 *  release: `--es cmd release`
 * Sentences s1, s2, s3, s6 are the fixture's (scripts/readaloud/fixtures/make_synth_wait_epub.py). Needs the Supertonic pack
 * on disk. Everything runs on one thread named synth-probe; the process must stay alive (Parrot in front).
 */
class SynthProbeReceiver : BroadcastReceiver(), KoinComponent {
    override fun onReceive(context: Context, intent: Intent) {
        val extras = intent.extras ?: return
        val cmd = extras.getString("cmd") ?: return
        val spec = extras.getString("spec").orEmpty()
        exec.submit {
            try {
                when (cmd) {
                    "load" -> load(parse(spec))
                    "kload" -> kokoroLoad(parse(spec))
                    "krun" -> kokoroRun(
                        extras.getString("text") ?: "s3", extras.getInt("reps", 1), extras.getInt("gap", 0), extras.getInt("speaker", 3),
                    )
                    "run" -> run(
                        extras.getString("text") ?: "s3", extras.getInt("reps", 1), extras.getInt("gap", 0),
                        extras.getInt("seed", 42), extras.getBoolean("base", false), extras.getBoolean("split", false),
                        extras.getString("tag"), context.filesDir, extras.getString("wav"), extras.getInt("steps", 8), extras.getInt("voice", ELLIOT),
                    )
                    "release" -> release()
                    "pin" -> pin(extras.getString("mask") ?: "ff")
                }
            } catch (t: Throwable) {
                Log.e(TAG, "FAILED cmd=$cmd: $t", t)
            }
        }
    }

    private fun parse(spec: String): Map<String, String> =
        spec.split(';').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }

    private fun load(s: Map<String, String>) {
        release()
        s["prio"]?.let { Process.setThreadPriority(it.toInt()) }
        val files = get<TtsModelManager>().supertonicModelFilesIfPresent() ?: error("no Supertonic pack on disk")
        val threads = s["threads"]?.toInt() ?: deviceIntraOpThreads
        val paths = listOf(files.durationPredictor, files.textEncoder, files.vectorEstimator, files.vocoder).map { it.toString() }
        val started = SystemClock.elapsedRealtime()
        sessions = paths.map { if (s["prod"] == "1") openOnnxSession(it, threads) else ProbeSession(it, threads, s) }
        json = files.ttsJson.toFile().readText()
        indexer = files.unicodeIndexer.toFile().readBytes()
        voice = files.voiceStyle.toFile().readBytes()
        loadedSpec = s
        Log.i(TAG, "READY t=${SystemClock.elapsedRealtime()} pid=${Process.myPid()} loadMs=${SystemClock.elapsedRealtime() - started} threads=$threads spec=$s")
    }

    private fun kokoroLoad(s: Map<String, String>) {
        release()
        val files = get<TtsModelManager>().kokoroModelFilesIfPresent() ?: error("no Kokoro pack on disk")
        val threads = s["threads"]?.toInt() ?: deviceIntraOpThreads
        val dir = files.directory
        val started = SystemClock.elapsedRealtime()
        val session = if (s["prod"] == "1") openOnnxSession(files.model.toString(), threads) else ProbeSession(files.model.toString(), threads, s)
        sessions = listOf(session)
        kokoro = KokoroOnnx(session, File(files.voices.toString()).readBytes(), KokoroTokens(File(files.tokens.toString()).readText())) { british ->
            KokoroG2p.load(dir, british)
        }
        loadedSpec = s
        Log.i(TAG, "READY t=${SystemClock.elapsedRealtime()} pid=${Process.myPid()} loadMs=${SystemClock.elapsedRealtime() - started} threads=$threads kokoro spec=$s")
    }

    private fun kokoroRun(text: String, reps: Int, gapMs: Int, speaker: Int) {
        val engine = kokoro ?: error("kload first")
        val sentence = SENTENCES.getValue(text)
        repeat(reps) { rep ->
            if (rep > 0 && gapMs > 0) Thread.sleep(gapMs.toLong())
            val t0 = SystemClock.elapsedRealtime()
            Log.i(TAG, "RUN_START t=$t0 text=$text rep=$rep kokoro")
            val pcm = engine.generate(sentence, speaker, 1f, false)!!
            val t1 = SystemClock.elapsedRealtime()
            Log.i(TAG, "RUN_END t=$t1 text=$text rep=$rep genMs=${t1 - t0} samples=${pcm.size} sha=${sha256(pcm)} maxAbs=${pcm.maxOf { abs(it) }}")
        }
    }

    private fun run(text: String, reps: Int, gapMs: Int, seed: Int, base: Boolean, split: Boolean, tag: String?, filesDir: File, wav: String?, steps: Int, voiceId: Int) {
        val sentence = SENTENCES[text] ?: ""
        val pieces = if (text == "p456") listOf("So we begin.", SENTENCES.getValue("s5"), SENTENCES.getValue("s6")) else if (split) {
            val mid = sentence.length / 2
            val cut = sentence.indices.filter { sentence[it] == ',' }.minByOrNull { abs(it - mid) }!! + 1
            listOf(sentence.substring(0, cut).trim(), sentence.substring(cut).trim())
        } else listOf(sentence)
        repeat(reps) { rep ->
            if (rep > 0 && gapMs > 0) Thread.sleep(gapMs.toLong())
            loadedSpec["runprio"]?.let { Process.setThreadPriority(it.toInt()) }
            val engine = SupertonicOnnx(sessions[0], sessions[1], sessions[2], sessions[3], json, indexer, voice, Random(seed))
            val parts = mutableListOf<FloatArray>()
            val sampler = tag?.let { Sampler(File(filesDir, "probe/$it-$rep.txt")).also(Thread::start) }
            val t0 = SystemClock.elapsedRealtime()
            Log.i(TAG, "RUN_START t=$t0 text=$text rep=$rep split=$split tag=$tag steps=$steps voice=$voiceId")
            val times = pieces.map { piece ->
                val p0 = SystemClock.elapsedRealtime()
                parts += engine.generate(piece, voiceId, 1f, steps, "en")!!
                SystemClock.elapsedRealtime() - p0
            }
            val t1 = SystemClock.elapsedRealtime()
            sampler?.stopAndJoin()
            val pcm = if (parts.size > 1 && !split) parts.reduce { a, b -> a + b } else parts.first()
            if (wav != null && rep == reps - 1) writeWav(File(filesDir, "wav/$wav.wav"), pcm)
            val sha = if (split) "-" else sha256(pcm)
            var diff = ""
            if (base) baseline = pcm
            else if (!split) baseline?.let { diff = compare(it, pcm) }
            Log.i(TAG, "RUN_END t=$t1 text=$text rep=$rep genMs=${t1 - t0} pieceMs=$times samples=${pcm.size} sha=$sha $diff")
        }
    }

    /**
     * Every 100 ms: "T <elapsedRealtime ms>", every thread's /proc/self/task/<tid>/stat, "F" cpu0..7 scaling_cur_freq (kHz),
     * every 5th "Z" the cpu-*-usr thermal zones (milli C). Same line formats as scripts/readaloud/thread_sampler.sh.
     */
    private class Sampler(private val out: File) : Thread("probe-sampler") {
        @Volatile private var stop = false
        private val zones = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }.orEmpty()
            .filter { z -> runCatching { File(z, "type").readText().trim().let { it.startsWith("cpu-") && it.endsWith("-usr") } }.getOrDefault(false) }
            .sortedBy { it.name }
        fun stopAndJoin() { stop = true; join() }
        override fun run() {
            out.parentFile?.mkdirs()
            val sb = StringBuilder()
            var n = 0
            while (!stop) {
                val started = SystemClock.elapsedRealtime()
                sb.append("T ").append(started).append('\n')
                File("/proc/self/task").listFiles()?.forEach { task ->
                    runCatching { sb.append(File(task, "stat").readText().trimEnd()).append('\n') }
                }
                sb.append("F ")
                for (c in 0..7) sb.append(runCatching { File("/sys/devices/system/cpu/cpu$c/cpufreq/scaling_cur_freq").readText().trim() }.getOrDefault("?")).append(' ')
                sb.append('\n')
                if (n++ % 5 == 0) {
                    sb.append("Z ")
                    zones.forEach { z -> sb.append(runCatching { File(z, "temp").readText().trim() }.getOrDefault("?")).append(' ') }
                    sb.append('\n')
                }
                sleep(maxOf(1L, 100 - (SystemClock.elapsedRealtime() - started)))
            }
            out.writeText(sb.toString())
        }
    }

    private fun compare(a: FloatArray, b: FloatArray): String {
        if (a.size != b.size) return "PCM differs (length ${a.size} vs ${b.size})"
        var maxDiff = 0f; var sig = 0.0; var err = 0.0
        for (i in a.indices) {
            val d = a[i] - b[i]
            maxDiff = maxOf(maxDiff, abs(d)); sig += a[i].toDouble() * a[i]; err += d.toDouble() * d
        }
        return if (maxDiff == 0f) "identical" else "PCM differs maxAbs=$maxDiff snrDb=${"%.1f".format(10 * log10(sig / err))}"
    }

    /** 16-bit mono PCM WAV at the model's own rate (tts.json ae.sample_rate), clipped to [-1, 1]. */
    private fun writeWav(out: File, pcm: FloatArray) {
        val rate = Regex("\"sample_rate\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toInt() ?: 44100
        out.parentFile?.mkdirs()
        val n = pcm.size * 2
        val b = ByteBuffer.allocate(44 + n).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n)
        pcm.forEach { b.putShort((it.coerceIn(-1f, 1f) * 32767f).toInt().toShort()) }
        out.writeBytes(b.array())
        Log.i(TAG, "WAV ${out.name} rate=$rate samples=${pcm.size}")
    }

    private fun sha256(pcm: FloatArray): String {
        val bytes = ByteBuffer.allocate(pcm.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(pcm) }.array()
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(16)
    }

    /** `--es cmd pin --es mask f0`: taskset -ap on this process from inside it (run-as taskset is denied by SELinux). */
    private fun pin(mask: String) {
        val p = ProcessBuilder("taskset", "-ap", mask, Process.myPid().toString()).redirectErrorStream(true).start()
        val exit = p.waitFor()
        // taskset prints masks wrongly on this toybox (bits 5 and 7 drop out); the kernel's own list is the truth.
        val allowed = File("/proc/self/task").listFiles().orEmpty().mapNotNull { task ->
            runCatching { File(task, "status").readLines().first { it.startsWith("Cpus_allowed_list") }.substringAfter(':').trim() }.getOrNull()
        }.groupingBy { it }.eachCount()
        Log.i(TAG, "PIN mask=$mask exit=$exit threadsByAllowedCpus=$allowed")
    }

    private fun release() {
        kokoro = null
        sessions.forEach { runCatching { it.close() } }
        sessions = emptyList()
    }

    /** The production wrapper (OrtOnnxSession) with the options a spec names; inputs are heap buffers, not pooled. */
    private class ProbeSession(modelPath: String, threads: Int, s: Map<String, String>) : OnnxSession {
        private val env = OrtEnvironment.getEnvironment()
        private val session: OrtSession = OrtSession.SessionOptions().use { o ->
            o.setIntraOpNumThreads(threads)
            o.addConfigEntry("session.force_spinning_stop", s["fstop"] ?: "1")
            s["spin"]?.let { o.addConfigEntry("session.intra_op.allow_spinning", it) }
            s["dyn"]?.let { o.addConfigEntry("session.dynamic_block_base", it) }
            s["denorm"]?.let { o.addConfigEntry("session.set_denormal_as_zero", it) }
            if (s["opt"] == "ALL") o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            s["mempat"]?.let { o.setMemoryPatternOptimization(it == "1") }
            if (s["xnn"] == "1") o.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
            // synth-wait-r3: other execution providers; ORT keeps the CPU provider as fallback for every node they do not take.
            when (s["ep"]) {
                "nnapi" -> o.addNnapi(
                    java.util.EnumSet.noneOf(NNAPIFlags::class.java).also { f ->
                        s["nnflags"].orEmpty().split(',').forEach {
                            when (it) { "fp16" -> f += NNAPIFlags.USE_FP16; "nchw" -> f += NNAPIFlags.USE_NCHW; "cpudis" -> f += NNAPIFlags.CPU_DISABLED; "cpuonly" -> f += NNAPIFlags.CPU_ONLY }
                        }
                    },
                )
            }
            s["sym"]?.let { parseOpts(it).forEach { (k, v) -> o.setSymbolicDimensionValue(k, v.toLong()) } } // fixes dynamic dims by name
            if (s["vlog"] == "1") { // ORT's own "Node placements" report goes to logcat tag onnxruntime
                o.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_VERBOSE)
                o.setSessionLogVerbosityLevel(0)
            }
            env.createSession(modelPath, o)
        }
        init {
            Log.i(TAG, "SHAPES ${File(modelPath).name} in=${session.inputInfo.map { it.key to it.value.info.toString() }} out=${session.outputInfo.map { it.key to it.value.info.toString() }}")
        }
        private val names = session.inputNames.toList()
        private val modelName = File(modelPath).name.substringBefore('.')
        override val metadata: Map<String, String> = session.metadata.customMetadata
        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats {
            val tensors = inputs.map {
                when (it) {
                    is OnnxTensorData.Floats -> OnnxTensor.createTensor(env, FloatBuffer.wrap(it.data), it.shape)
                    is OnnxTensorData.Longs -> OnnxTensor.createTensor(env, LongBuffer.wrap(it.data), it.shape)
                }
            }
            val enteredAt = System.nanoTime()
            try {
                session.run(names.zip(tensors).toMap()).use { r ->
                    val runMs = (System.nanoTime() - enteredAt) / 1_000_000
                    val out = r.get(0) as OnnxTensor
                    val fb = out.floatBuffer
                    Log.d("OrtRun", "$modelName inMs=0 runMs=$runMs outMs=0")
                    return OnnxTensorData.Floats(FloatArray(fb.remaining()).also { fb.get(it) }, out.info.shape)
                }
            } finally {
                tensors.forEach(OnnxTensor::close)
            }
        }
        override fun close() = session.close()
    }

    private companion object {
        const val TAG = "SynthProbe"
        fun parseOpts(v: String): Map<String, String> =
            v.split(',').filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':') }
        const val ELLIOT = 9
        val exec = Executors.newSingleThreadExecutor { Thread(it, "synth-probe") }
        var sessions: List<OnnxSession> = emptyList()
        var json = ""; var indexer = ByteArray(0); var voice = ByteArray(0)
        var loadedSpec: Map<String, String> = emptyMap()
        var baseline: FloatArray? = null
        var kokoro: KokoroOnnx? = null
        val SENTENCES = mapOf(
            "s1" to "Hi all.",
            "s2" to "Good start.",
            "s3" to "When the morning train reached the old harbour town, the passengers stepped down onto the wet platform, " +
                "collected their heavy bags, and walked toward the lamplit square, where the market was waking.",
            "s5" to "The market sold bread, fish, and bright paper lanterns that swayed above the stalls.",
            "s6" to "A tall woman near the fountain counted her coins twice, then smiled, because the baker had offered her a loaf, " +
                "a jar of honey, and a small cake for just one price.",
        )
    }
}
