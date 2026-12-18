package com.retro99.reader.ui.align

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import com.retro99.epub.implementation.narration.NarrationTrack
import com.retro99.epub.implementation.narration.buildNarratedEpub
import com.retro99.epub.implementation.narration.narrationBookWords
import com.retro99.reader.domain.align.CtcVocabulary
import com.retro99.reader.domain.align.PauseFinder
import com.retro99.reader.ui.navigator.splitSentences
import com.retro99.reader.ui.tts.openOnnxSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.Path.Companion.toOkioPath
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** One audio file of the audiobook: a local path, a `content:` URI or an https URL (Audiobookshelf) with its headers. */
@Serializable
class PairTrack(val source: String, val name: String, val mediaType: String = "audio/mpeg", val headers: Map<String, String> = emptyMap())

/**
 * What a pairing job needs, and the record that the pair exists: the pairer writes it to `align/<pairId>/pair.json`
 * before the job starts and adds [narratedId] (the library book of the narrated edition) when it is imported.
 */
@Serializable
data class PairSpec(
    val pairId: String,
    val ebookPath: String,
    val tracks: List<PairTrack>,
    val title: String = "",
    val ctcGaps: Boolean = true,
    val ebookId: String = "",
    val audioId: String = "",
    val narratedId: String = "",
    val narratedTitle: String = "",
)

/** What the pairer needs from the job that listens to the audiobook: swapped for a fake in its tests. */
interface AlignJob {
    fun pairDir(pairId: String): File

    /** Ids of the pairs on disk (the folders of `align/`). */
    fun pairIds(): List<String>

    /** Runs the whole pairing and answers the narrated EPUB; progress goes to [AlignProgressHub]. */
    suspend fun run(spec: PairSpec): File

    /** Bytes of the speech model still to download (0 when it is on the phone). */
    fun modelBytesMissing(): Long

    /** Free bytes where the job writes. */
    fun freeBytes(): Long
}

/** Wall time per stage, what the phone was doing, and how much of the book got a time. */
@Serializable
class AlignReport(
    val audioMs: Long = 0, val modelMs: Long = 0, val fetchMs: Long = 0, val decodeMs: Long = 0, val speechMs: Long = 0,
    val resampleMs: Long = 0, val speechWallMs: Long = 0, val gapsAsked: Int = 0, val gapsTimed: Int = 0, val matchMs: Long = 0, val buildMs: Long = 0, val units: Int = 0, val timedUnits: Int = 0,
    val startTempC: Float = 0f, val endTempC: Float = 0f, val startLevel: Int = 0, val endLevel: Int = 0,
    val charging: Boolean = false, val heardWords: Int = 0, val pausesAsked: Int = 0,
)

enum class AlignStage { MODEL, FETCH, SPEECH, BUILD, DONE, FAILED }

data class AlignStatus(val stage: AlignStage, val fraction: Float = 0f)

/** Where a pairing is, for the screen: one entry per pair id. */
@Single
class AlignProgressHub {
    private val all = MutableStateFlow<Map<String, AlignStatus>>(emptyMap())
    fun flow(pairId: String): Flow<AlignStatus?> = all.map { it[pairId] }
    private val reached = java.util.concurrent.ConcurrentHashMap<String, AlignStage>()
    fun set(pairId: String, status: AlignStatus?) {
        // Read synchronously at a throw site (a collector may not have run yet); FAILED is what a job sets on its way out.
        if (status == null) reached.remove(pairId) else if (status.stage != AlignStage.FAILED) reached[pairId] = status.stage
        all.update { if (status == null) it - pairId else it + (pairId to status) }
    }
    /** The last stage [pairId]'s job set that was not FAILED. */
    fun lastStage(pairId: String): AlignStage? = reached[pairId]
}

private fun sentenceRanges(text: String): List<IntRange> = splitSentences(text).filter { it.end > it.start }.map { it.start until it.end }

internal val SpecJson = Json { ignoreUnknownKeys = true; prettyPrint = true }
private val json = SpecJson

/**
 * The whole pairing of one ebook with one audiobook on this phone: model, audio files, speech pass (resumable),
 * matching, and the narrated EPUB at `align/<pairId>/narrated.epub`. Importing that file as a book is the screen's job.
 */
@Single(binds = [AlignJob::class])
class AlignRunner(
    @Provided private val context: Context,
    private val models: AlignModelManager,
    private val hub: AlignProgressHub,
) : AlignJob {
    override fun pairDir(pairId: String) = File(context.filesDir, "align/$pairId")

    override fun pairIds(): List<String> = File(context.filesDir, "align").listFiles().orEmpty().filter { it.isDirectory }.map { it.name }

    override fun modelBytesMissing(): Long = models.downloadBytesNeeded()

    override fun freeBytes(): Long = context.filesDir.usableSpace

    override suspend fun run(spec: PairSpec): File = withContext(Dispatchers.Default) {
        val dir = pairDir(spec.pairId).also { it.mkdirs() }
        val narrated = File(dir, "narrated.epub")
        try {
            val started = battery()
            var t = System.nanoTime()
            fun lap(): Long = ((System.nanoTime() - t) / 1_000_000).also { t = System.nanoTime() }

            hub.set(spec.pairId, AlignStatus(AlignStage.MODEL))
            val model = models.ensure { done, total -> hub.set(spec.pairId, AlignStatus(AlignStage.MODEL, done.toFloat() / total)) }
            val modelMs = lap()

            hub.set(spec.pairId, AlignStatus(AlignStage.FETCH))
            val files = spec.tracks.mapIndexed { i, track -> fetch(dir, i, track) }
            val fetchMs = lap()

            speechNs = 0L
            AndroidTrackAudio.resampleNs = 0L
            AndroidTrackAudio.busyNs = 0L
            val tracks = files.map { AndroidTrackAudio(it) }
            var matchMs = 0L
            var speechTotal = 0L
            var speechMs = 0L
            var decodeMs = 0L
            var resampleMs = 0L
            var gapsAsked = 0
            var pausesAsked = 0
            var gapsTimed = 0
            val session = openOnnxSession(model.model.toString(), numThreads = 2)
            val speech: AsrResult
            val result: com.retro99.epub.implementation.narration.BuildResult
            try {
                val vocabularyTokens = parseTokens(model.tokens.toFile().readText())
                val recognizer = NemoCtcRecognizer(session, vocabularyTokens)
                val timedRecognizer = WindowRecognizer { samples -> val s = System.nanoTime(); recognizer.recognize(samples).also { speechNs += System.nanoTime() - s } }
                val bookWords = narrationBookWords(File(spec.ebookPath), ::sentenceRanges)
                val job = AsrJob(tracks, timedRecognizer, File(dir, "asr.jsonl").toOkioPath(), bookWords = bookWords)
                speech = coroutineScope {
                    val watcher = launch { job.progress.collect { hub.set(spec.pairId, AlignStatus(AlignStage.SPEECH, it.fraction)) } }
                    try { job.run() } finally { watcher.cancel() }
                }
                speechTotal = lap()
                speechMs = speechNs / 1_000_000
                decodeMs = AndroidTrackAudio.busyNs / 1_000_000 // decode + resample on its own thread, overlapping the model; the gap stage reads audio too, so it is read here
                resampleMs = AndroidTrackAudio.resampleNs / 1_000_000
                hub.set(spec.pairId, AlignStatus(AlignStage.BUILD))
                val audio = timelineAudio(tracks, speech.trackDurationsMs)
                val gapAligner = if (spec.ctcGaps) CtcGapAligner(CtcVocabulary(vocabularyTokens), audio, { recognizer.logProbs(it) }) else null
                val pauses = if (spec.ctcGaps) pauseFinder(speech.loudness, speech.trackDurationsMs).let { inner -> PauseFinder { pausesAsked++; inner.pauseEnd(it) } } else null
                result = buildNarratedEpub(
                    source = File(spec.ebookPath),
                    output = narrated,
                    tracks = spec.tracks.indices.map { i -> NarrationTrack(files[i], "audio/${files[i].name}", spec.tracks[i].mediaType, speech.trackDurationsMs[i]) },
                    split = ::sentenceRanges,
                    title = spec.title.takeIf { it.isNotEmpty() },
                    timing = { chapters ->
                        val s = System.nanoTime()
                        timeUnits(chapters, speech.words, speech.trackDurationsMs, gapAligner, pauses, speech.loudness).also { matchMs = (System.nanoTime() - s) / 1_000_000; gapsAsked = gapAligner?.asked ?: 0; gapsTimed = gapAligner?.timed ?: 0 }
                    },
                )
            } finally {
                session.close()
            }
            val buildMs = lap() - matchMs
            val ended = battery()
            val report = AlignReport(
                audioMs = speech.trackDurationsMs.sum(), modelMs = modelMs, fetchMs = fetchMs, decodeMs = decodeMs, speechMs = speechMs,
                resampleMs = resampleMs, speechWallMs = speechTotal, gapsAsked = gapsAsked, gapsTimed = gapsTimed, matchMs = matchMs, buildMs = buildMs, units = result.unitsTotal, timedUnits = result.unitsTimed,
                startTempC = started.tempC, endTempC = ended.tempC, startLevel = started.level, endLevel = ended.level,
                charging = started.charging && ended.charging, heardWords = speech.words.size, pausesAsked = pausesAsked,
            )
            File(dir, "report.json").writeText(json.encodeToString(AlignReport.serializer(), report))
            Log.i(TAG, "pair ${spec.pairId}: ${json.encodeToString(AlignReport.serializer(), report).replace('\n', ' ')}")
            hub.set(spec.pairId, AlignStatus(AlignStage.DONE, 1f))
            narrated
        } catch (error: Throwable) {
            hub.set(spec.pairId, AlignStatus(AlignStage.FAILED))
            throw error
        }
    }

    private var speechNs = 0L

    /** The audio as a local file in the pair's folder (resumed when a download was cut), or the file itself when it is one. */
    private fun fetch(dir: File, index: Int, track: PairTrack): File {
        val local = File(track.source)
        if (!track.source.startsWith("http") && !track.source.startsWith("content:") && local.isFile) return local
        val target = File(File(dir, "audio").also { it.mkdirs() }, "%03d-%s".format(index, track.name.replace(Regex("[^A-Za-z0-9._-]"), "_")))
        if (target.isFile) return target
        val part = File(target.path + ".part")
        if (track.source.startsWith("content:")) {
            context.contentResolver.openInputStream(android.net.Uri.parse(track.source))!!.use { input -> part.outputStream().use { input.copyTo(it) } }
        } else {
            val have = if (part.isFile) part.length() else 0L
            val connection = URL(track.source).openConnection() as HttpURLConnection
            track.headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            val append = connection.responseCode == 206
            check(connection.responseCode in 200..299) { "Audio download failed (${connection.responseCode})" }
            connection.inputStream.use { input -> java.io.FileOutputStream(part, append).use { input.copyTo(it) } }
        }
        check(part.renameTo(target)) { "Could not save ${track.name}" }
        return target
    }

    private class Battery(val tempC: Float, val level: Int, val charging: Boolean)

    private fun battery(): Battery {
        val intent: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return Battery(
            tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f,
            level = (intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0) * 100 / scale,
            charging = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
        )
    }

    private companion object {
        const val TAG = "AlignRunner"
    }
}

/** The job the screen left in `align/<pairId>/pair.json`, or null when it is missing or unreadable. */
fun AlignRunner.readPairSpec(pairId: String): PairSpec? =
    runCatching { json.decodeFromString(PairSpec.serializer(), File(pairDir(pairId), "pair.json").readText()) }.getOrNull()

/** Writes the job so the worker can read it; also the record that the pair exists. */
fun AlignRunner.writePairSpec(spec: PairSpec) {
    pairDir(spec.pairId).mkdirs()
    File(pairDir(spec.pairId), "pair.json").writeText(json.encodeToString(PairSpec.serializer(), spec))
}
