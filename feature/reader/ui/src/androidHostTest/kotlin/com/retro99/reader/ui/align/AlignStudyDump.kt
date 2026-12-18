package com.retro99.reader.ui.align

import com.retro99.epub.implementation.narration.NarrationTrack
import com.retro99.epub.implementation.narration.UnitTime
import com.retro99.epub.implementation.narration.buildNarratedEpub
import com.retro99.reader.domain.align.CtcVocabulary
import com.retro99.reader.ui.navigator.splitSentences
import com.retro99.reader.ui.tts.openOnnxSession
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.Path.Companion.toOkioPath
import org.junit.Assume.assumeTrue
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test

/**
 * Accuracy study, not a regression test: runs the app's own pipeline (speech pass, matcher, sentence splitter,
 * narrated EPUB builder) on the Mac for every case in `~/ParrotTestServers/align-study/cases/<case>/`
 * (`book.epub`, `wav/NN.wav` = 16 kHz mono 16-bit files in order) and writes `<out>/<case>/ours.json`:
 * every sentence unit with the start and end the pipeline gave it on the audiobook's timeline (-1: no time).
 * Runs only when asked: `PARROT_ALIGN_STUDY_OUT=<out folder, e.g. build/align-study>` in the environment. It reads the cases
 * folder and writes nothing there (QA-BUG-0501: it used to rewrite the shared folder on every full host run).
 * The speech pass is kept in `<out>/<case>/asr.jsonl`; copy a case's own `asr.jsonl` there first to reuse an earlier pass
 * (one made before loudness was kept: the dump then takes the loudness from the wav files with the same function).
 */
class AlignStudyDump {

    // `~/ParrotTestServers/align-study/override.txt` (two lines: model folder, cases folder) points a run at another model or case set.
    private val override = File(System.getProperty("user.home"), "ParrotTestServers/align-study/override.txt").takeIf { it.isFile }?.readLines()
    private val model = File(override?.get(0) ?: (System.getProperty("user.home") + "/.cache/parrot-align-model"))
    private val out = System.getenv("PARROT_ALIGN_STUDY_OUT")?.let(::File)
    private val root = File(System.getenv("PARROT_ALIGN_STUDY_CASES") ?: override?.get(1) ?: (System.getProperty("user.home") + "/ParrotTestServers/align-study/cases"))

    @Serializable
    class OurUnit(val text: String, val ms: Long, val track: Int = -1, val localMs: Long = -1, val endMs: Long = -1)

    @Serializable
    class Ours(val trackDurationsMs: List<Long>, val heardWords: Int, val units: List<OurUnit>)

    private class WavAudio(private val file: File) : TrackAudio {
        override val durationMs: Long = (file.length() - 44) * 1000 / 32_000
        override suspend fun stream(fromMs: Long, onChunk: suspend (FloatArray) -> Unit) {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(44 + fromMs * 32)
                val bytes = ByteArray(32_000)
                while (true) {
                    val n = raf.read(bytes)
                    if (n <= 1) break
                    val b = ByteBuffer.wrap(bytes, 0, n - n % 2).order(ByteOrder.LITTLE_ENDIAN)
                    onChunk(FloatArray(n / 2) { b.short / 32768f })
                }
            }
        }
    }

    @Test
    fun `dump our sentence times for every study case`() {
        assumeTrue(out != null && File(model, "model.int8.onnx").isFile && root.isDirectory)
        val tokenList = parseTokens(File(model, "tokens.txt").readText())
        val session = openOnnxSession(File(model, "model.int8.onnx").path, numThreads = 2)
        val recognizer = NemoCtcRecognizer(session, tokenList)
        val useGaps = !File(root, "no-gaps.txt").isFile
        val only = File(root, "run-only.txt").takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() }
        for (case in root.listFiles().orEmpty().filter { File(it, "book.epub").isFile }.sortedBy { it.name }) {
            if (only != null && case.name !in only) continue
            val wavs = File(case, "wav").listFiles().orEmpty().filter { it.extension == "wav" }.sortedBy { it.name }
            val dest = File(out, case.name).also { it.mkdirs() }
            val result = runBlocking { AsrJob(wavs.map { WavAudio(it) }, WindowRecognizer { recognizer.recognize(it) }, File(dest, "asr.jsonl").toOkioPath()).run() }
            val heard = result.words
            val durations = result.trackDurationsMs
            val loudness = wavs.indices.map { result.loudness[it] ?: runBlocking { com.retro99.reader.domain.align.loudness(WavAudio(wavs[it]).read(0, durations[it]), AsrJob.SAMPLE_RATE) } }
            File(dest, "ctc-trace.txt").delete()
            val dumped = ArrayList<OurUnit>()
            var gapAligner: CtcGapAligner? = null
            val offsets = durations.runningFold(0L) { a, b -> a + b }
            buildNarratedEpub(
                source = File(case, "book.epub"),
                output = File(dest, "narrated.epub"),
                tracks = wavs.indices.map { NarrationTrack(wavs[it], "audio/${wavs[it].name}", "audio/wav", durations[it]) },
                split = { text -> splitSentences(text).filter { it.end > it.start }.map { it.start until it.end } },
                timing = { chapters ->
                    gapAligner = if (useGaps) CtcGapAligner(CtcVocabulary(tokenList), timelineAudio(wavs.map { WavAudio(it) }, durations), { recognizer.logProbs(it) }, trace = { File(dest, "ctc-trace.txt").appendText(it + "\n") }) else null
                    val traced = gapAligner?.let { inner -> com.retro99.reader.domain.align.GapAligner { tokens, before, after, from, to ->
                        inner.align(tokens, before, after, from, to).also { if (before == 0) File(dest, "ctc-trace.txt").appendText("HEAD ${tokens.size - after}+$after from=$from to=$to -> ${it?.toList()} ${tokens.takeLast(after + 3)}\n") }
                    } }
                    val times: List<List<UnitTime?>> = timeUnits(chapters, heard, durations, traced, if (useGaps) pauseFinder(loudness, durations) else null, loudness)
                    val flat = chapters.flatten().flatMap { it.text.split(Regex("\\s+")).filter(String::isNotEmpty) }
                    File(dest, "words.tsv").writeText(flat.zip(com.retro99.reader.domain.align.alignWords(flat, heard).toList()).joinToString("\n") { "${it.first}\t${it.second}" })
                    chapters.forEachIndexed { c, units -> units.forEachIndexed { u, unit ->
                        val t = times[c][u]
                        dumped += OurUnit(unit.text, if (t == null) -1 else offsets[t.trackIndex] + t.beginMs, t?.trackIndex ?: -1, t?.beginMs ?: -1, if (t == null) -1 else offsets[t.trackIndex] + t.endMs)
                    } }
                    times
                },
            )
            File(dest, "ours.json").writeText(Json.encodeToString(Ours.serializer(), Ours(durations, heard.size, dumped)))
            File(dest, "narrated.epub").delete()
            println("study${case.name}: ${dumped.size} units, ${dumped.count { it.ms >= 0 }} timed, ${heard.size} heard words, ctc gaps timed ${gapAligner?.timed}/${gapAligner?.asked}")
        }
        session.close()
    }
}
