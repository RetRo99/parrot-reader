package com.retro99.reader.ui.align

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.domain.align.HeardWord
import com.retro99.reader.domain.align.EARLY_CHECK_MS
import com.retro99.reader.domain.align.LOUDNESS_FRAME_MS
import com.retro99.reader.domain.align.loudness
import com.retro99.reader.domain.align.MIN_MATCH_SHARE
import com.retro99.reader.domain.align.matchShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import kotlin.concurrent.Volatile
import okio.buffer
import okio.use
import kotlin.math.min

/** One audio file of the audiobook, decoded as a stream of 16 kHz mono floats. */
internal interface TrackAudio {
    /** From the file's own metadata; the real length is counted while decoding. */
    val durationMs: Long

    /** Calls [onChunk] with consecutive samples, the first being exactly the one at [fromMs]. */
    suspend fun stream(fromMs: Long, onChunk: suspend (FloatArray) -> Unit)

    /** The samples from [fromMs] to [toMs] of this file (fewer at its end), read by stopping [stream] when it has enough. */
    suspend fun read(fromMs: Long, toMs: Long): FloatArray {
        val need = ((toMs - fromMs) * AsrJob.SAMPLE_RATE / 1000).toInt()
        val out = FloatArray(need)
        var n = 0
        try {
            stream(fromMs) { chunk ->
                val take = min(chunk.size, need - n)
                chunk.copyInto(out, n, 0, take)
                n += take
                if (n >= need) throw EnoughAudio()
            }
        } catch (_: EnoughAudio) {
        }
        return if (n == need) out else out.copyOf(n)
    }
}

private class EnoughAudio : Throwable()

/** How far the speech pass got. [totalMs] comes from the files' metadata and may differ a little from the audio. */
internal data class AlignProgress(val doneMs: Long = 0, val totalMs: Long = 0, val finished: Boolean = false) {
    val fraction: Float get() = if (totalMs <= 0) 0f else (doneMs.toFloat() / totalMs).coerceIn(0f, 1f)
}

/**
 * What the speech pass heard on one timeline made of the files back to back, how long each file is, and how loud each file is
 * ([loudness] per file; null for a file whose windows come from a checkpoint written before loudness was kept).
 */
internal class AsrResult(val words: List<HeardWord>, val trackDurationsMs: List<Long>, val loudness: List<ByteArray?> = emptyList())

/** The audio is not this book: too few of the words heard are in its text. */
internal class BooksDontMatch : Exception("The audiobook does not match the ebook")

@Serializable
private class CheckpointLine(
    val track: Int,
    val window: Int? = null,
    val ms: List<Long> = emptyList(),
    val tok: List<String> = emptyList(),
    val durationMs: Long? = null,
    /** The window's [loudness], one char per 10 ms (code [DB_ZERO] + dB): its first 27 s, all of it for a file's last window, so the lines of a file laid end to end are the file's curve. */
    val db: String? = null,
)

private const val DB_ZERO = 126

/**
 * Speech recognition over a whole audiobook in 30 s windows that overlap by 3 s (the tokens each window keeps
 * stop 1.5 s short of its ends, so nothing is heard twice). Every finished window is one line in [checkpoint]
 * (JSON lines, appended and flushed), so a run that is killed starts again at the first window not in the file.
 * A last line cut short by the kill is ignored and its window done again. The line also holds how loud the window's audio is,
 * so the pauses and sentence ends are found later without decoding anything again, and a resumed run has them for every window.
 */
internal class AsrJob(
    private val tracks: List<TrackAudio>,
    private val recognizer: WindowRecognizer,
    private val checkpoint: Path,
    private val fileSystem: FileSystem = systemFileSystem,
    private val bookWords: List<String>? = null,
) {
    private val state = MutableStateFlow(AlignProgress(totalMs = tracks.sumOf { it.durationMs }))
    val progress: StateFlow<AlignProgress> = state
    @Volatile private var checked = false
    @Volatile private var finishedMs = emptyList<Long>()

    suspend fun run(): AsrResult = withContext(Dispatchers.Default) {
        checkpoint.parent?.let(fileSystem::createDirectories)
        // A kill can leave a half line; end it so the next line starts on its own.
        if (fileSystem.exists(checkpoint) && !fileSystem.read(checkpoint) { readUtf8() }.let { it.isEmpty() || it.endsWith("\n") }) {
            fileSystem.appendingSink(checkpoint).buffer().use { it.writeUtf8("\n") }
        }
        val saved = readCheckpoint()
        val durations = LongArray(tracks.size) { saved.durations[it] ?: -1L }
        finishedMs = durations.toList()
        checked = false
        var doneMs = 0L
        for ((index, track) in tracks.withIndex()) {
            if (durations[index] >= 0) { doneMs += durations[index]; state.value = state.value.copy(doneMs = doneMs); continue }
            val firstWindow = saved.windows[index].size
            durations[index] = decodeTrack(index, track, firstWindow, doneMs)
            finishedMs = durations.toList()
            doneMs += durations[index]
        }
        val finalSaved = readCheckpoint()
        if (!checked) checkSameBook(finalSaved, durations.toList())
        state.value = state.value.copy(doneMs = doneMs, totalMs = doneMs, finished = true)
        AsrResult(finalSaved.words(durations.toList()), durations.toList(), finalSaved.loudness())
    }

    /** A window cut from the audio, waiting for the speech model; [last] is the file's final, shorter one. */
    private class Window(val index: Int, val samples: FloatArray, val last: Boolean)

    /**
     * Two coroutines: the producer decodes and resamples the file into 30 s windows and hands them over a small channel;
     * the consumer runs the speech model on them in order and appends each to the checkpoint. A throw in either stops both.
     */
    private suspend fun decodeTrack(index: Int, track: TrackAudio, firstWindow: Int, doneBefore: Long): Long = coroutineScope {
        val startMs = firstWindow * STEP_MS
        val windows = Channel<Window>(2)
        val consumer = launch(Dispatchers.Default) {
            for (w in windows) {
                val base = w.index * STEP_MS
                val low = if (w.index > 0) OVERLAP_MS / 2 else 0L
                val high = if (w.last) Long.MAX_VALUE else WINDOW_MS - OVERLAP_MS / 2
                val kept = recognizer.recognize(w.samples).filter { it.startMs in low until high }
                val level = loudness(w.samples, SAMPLE_RATE).let { if (w.last) it else it.copyOf((STEP_MS / LOUDNESS_FRAME_MS).toInt()) }
                append(CheckpointLine(index, w.index, kept.map { base + it.startMs }, kept.map { it.text }, db = CharArray(level.size) { (DB_ZERO + level[it]).toChar() }.concatToString()))
                state.value = state.value.copy(doneMs = doneBefore + min(base + WINDOW_MS, track.durationMs))
                if (!checked && state.value.doneMs >= EARLY_CHECK_MS) checkSameBook(readCheckpoint(), finishedMs)
            }
        }
        var window = firstWindow
        var buffer = FloatArray(WINDOW_SAMPLES + STEP_SAMPLES)
        var size = 0
        var received = 0L
        try {
            track.stream(startMs) { chunk ->
                currentCoroutineContext().ensureActive()
                received += chunk.size
                if (size + chunk.size > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + chunk.size))
                chunk.copyInto(buffer, size)
                size += chunk.size
                while (size > WINDOW_SAMPLES) {
                    windows.send(Window(window++, buffer.copyOf(WINDOW_SAMPLES), last = false))
                    buffer.copyInto(buffer, 0, STEP_SAMPLES, size)
                    size -= STEP_SAMPLES
                }
            }
            if (size >= MIN_SAMPLES) windows.send(Window(window, buffer.copyOf(size), last = true))
        } finally {
            windows.close()
        }
        consumer.join()
        val duration = if (received > 0) startMs + received * 1000 / SAMPLE_RATE else track.durationMs
        append(CheckpointLine(index, durationMs = duration))
        duration
    }

    /** Once, after the first ten minutes of audio (at the end for a shorter book): too few heard words in the text means another book. */
    private fun checkSameBook(saved: Saved, trackDurations: List<Long>) {
        checked = true
        val words = bookWords ?: return
        if (matchShare(words, saved.words(trackDurations)) < MIN_MATCH_SHARE) throw BooksDontMatch()
    }

    private fun append(line: CheckpointLine) {
        fileSystem.appendingSink(checkpoint).buffer().use { it.writeUtf8(JSON.encodeToString(CheckpointLine.serializer(), line)).writeUtf8("\n") }
    }

    private class Saved(val windows: List<List<CheckpointLine>>, val durations: Map<Int, Long>, val tracks: Int) {
        fun words(trackDurations: List<Long>): List<HeardWord> {
            val offsets = LongArray(tracks)
            for (i in 1 until tracks) offsets[i] = offsets[i - 1] + (trackDurations.getOrNull(i - 1) ?: 0L)
            val tokens = ArrayList<Pair<Long, String>>()
            for ((track, lines) in windows.withIndex()) for (line in lines) {
                line.ms.forEachIndexed { i, ms -> tokens += (offsets[track] + ms) to line.tok[i] }
            }
            val words = ArrayList<HeardWord>()
            val current = StringBuilder()
            var start = 0L
            var end = 0L
            fun flush() { if (current.isNotEmpty()) words += HeardWord(current.toString(), start, end); current.clear() }
            for ((ms, token) in tokens) {
                if (token.startsWith(WORD_START) || current.isEmpty()) { flush(); start = ms }
                end = ms
                current.append(token.removePrefix(WORD_START))
            }
            flush()
            return words.filter { it.text.isNotEmpty() }
        }

        fun loudness(): List<ByteArray?> = windows.map { lines ->
            if (lines.any { it.db == null }) null else lines.joinToString("") { it.db!! }.let { text -> ByteArray(text.length) { (text[it].code - DB_ZERO).toByte() } }
        }
    }

    private fun readCheckpoint(): Saved {
        val windows = List(tracks.size) { ArrayList<CheckpointLine>() }
        val durations = HashMap<Int, Long>()
        if (fileSystem.exists(checkpoint)) {
            for (text in fileSystem.read(checkpoint) { readUtf8() }.lines()) {
                // A line cut by the kill does not parse; its window is done again.
                val line = runCatching { JSON.decodeFromString(CheckpointLine.serializer(), text) }.getOrNull() ?: continue
                if (line.track !in tracks.indices) continue
                if (line.durationMs != null) durations[line.track] = line.durationMs
                else if (line.window == windows[line.track].size) windows[line.track] += line
            }
        }
        return Saved(windows, durations, tracks.size)
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW_MS = 30_000L
        const val OVERLAP_MS = 3_000L
        const val STEP_MS = WINDOW_MS - OVERLAP_MS
        private const val WINDOW_SAMPLES = (WINDOW_MS * SAMPLE_RATE / 1000).toInt()
        private const val STEP_SAMPLES = (STEP_MS * SAMPLE_RATE / 1000).toInt()
        private const val MIN_SAMPLES = SAMPLE_RATE / 10
        private const val WORD_START = "▁"
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}
