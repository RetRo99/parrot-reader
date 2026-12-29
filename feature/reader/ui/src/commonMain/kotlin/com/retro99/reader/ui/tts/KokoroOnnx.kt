package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.g2p.KokoroG2p
import com.retro99.g2p.KokoroTokens
import okio.EOFException
import okio.FileHandle
import okio.FileSystem
import okio.Path

/**
 * Kokoro v1.0 on a bare [OnnxSession], no sherpa-onnx and no espeak-ng
 * (docs/ios-read-aloud-plan.md section 3.8): text -> misaki phonemes ([KokoroG2p], lib/g2p)
 * -> token ids padded with a 0 at each end -> the model, with the speaker's style row from
 * voices.bin chosen by the number of tokens. The model's metadata gives the sample rate,
 * the speaker count and the style table's shape, as sherpa-onnx read them.
 *
 * Not thread safe: the synthesizer runs one generation at a time.
 */
class KokoroOnnx private constructor(
    private val session: OnnxSession,
    private val styles: StyleTable,
    private val tokens: KokoroTokens,
    /** Loads the front end for one accent; slow (two dictionaries), so call it off the main thread. */
    private val loadG2p: (british: Boolean) -> KokoroG2p,
) : AutoCloseable {

    /** The browser supplies the downloaded table, whose bytes stay immutable while the model uses it. */
    constructor(
        session: OnnxSession,
        voicesBin: ByteArray,
        tokens: KokoroTokens,
        loadG2p: (british: Boolean) -> KokoroG2p,
    ) : this(
        session,
        StyleTable(voicesBin.size.toLong(), { offset, count -> voicesBin.littleEndianFloats(offset.toInt(), count) }),
        tokens,
        loadG2p,
    )

    val sampleRate: Int = session.metadata["sample_rate"]?.toIntOrNull() ?: DEFAULT_SAMPLE_RATE
    private val numSpeakers: Int = session.metadata["n_speakers"]?.toIntOrNull() ?: 0

    // style_dim is "510,1,256": rows per speaker (the token limit) x 1 x style width.
    private val styleDims: List<Int> = (session.metadata["style_dim"] ?: "$MAX_TOKENS,1,$STYLE_WIDTH")
        .split(',').map { it.trim().toInt() }
    private val maxTokens = styleDims[0]
    private val styleWidth = styleDims[2]

    init {
        val floats = styles.bytes / 4
        require(floats == numSpeakers.toLong() * maxTokens * styleWidth) {
            "voices.bin holds $floats floats, the model expects $numSpeakers x $maxTokens x $styleWidth"
        }
    }

    // One accent at a time: each front end holds about 260k dictionary entries.
    private var g2p: KokoroG2p? = null

    /** Loads (or switches to) the front end for [british] now, so the first sentence does not wait for it. */
    fun prepareAccent(british: Boolean): KokoroG2p =
        g2p?.takeIf { it.british == british } ?: loadG2p(british).also { g2p = it }

    /** Token ids for [text], unpadded. */
    fun tokenIds(text: String, british: Boolean): IntArray =
        tokens.ids(prepareAccent(british).phonemize(text))

    /**
     * Audio for [text], or null when [isCancelled] turned true between chunks. A short silence
     * when the text has nothing to say (only punctuation, an emoji, a stray ">").
     */
    fun generate(
        text: String,
        speakerId: Int,
        speed: Float,
        british: Boolean,
        isCancelled: () -> Boolean = { false },
    ): FloatArray? = pipeline(text, speakerId, british) { chunk, sid ->
        if (isCancelled()) null else run(chunk, sid, speed)
    }

    /**
     * [generate] for a runtime whose model runs asynchronously (the web's onnxruntime-web):
     * the same pieces, given to [run] one at a time; cancelled with the calling coroutine.
     */
    suspend fun generateAsync(
        text: String,
        speakerId: Int,
        speed: Float,
        british: Boolean,
        run: suspend (List<OnnxTensorData>) -> FloatArray,
    ): FloatArray = pipeline(text, speakerId, british) { chunk, sid -> run(inputs(chunk, sid, speed)) }!!

    // One pipeline for both: text -> token ids -> pieces -> the model -> joined, pauses scaled.
    // Inline, so the suspending caller's [runPiece] may suspend. Null when a piece returns null.
    private inline fun pipeline(text: String, speakerId: Int, british: Boolean, runPiece: (IntArray, Int) -> FloatArray?): FloatArray? {
        if (!hasSomethingToSay(text)) return nothingToSaySilence(sampleRate)
        val sid = speakerId.takeIf { it in 0 until numSpeakers } ?: 0
        val ids = tokenIds(text, british)
        val pieces = mutableListOf<FloatArray>()
        for (chunk in chunkIds(ids, maxTokens - 2, spaceId = tokens.ids(" ").firstOrNull())) {
            pieces += playableRun { runPiece(chunk, sid) } ?: return null
        }
        val joined = joinPcm(pieces)
        return scaleSilence(joined, sampleRate).takeIf { it.isNotEmpty() } ?: nothingToSaySilence(sampleRate)
    }

    internal fun run(ids: IntArray, sid: Int, speed: Float): FloatArray = session.run(inputs(ids, sid, speed)).data

    /** The model's inputs for one piece: ids padded with a 0 at each end, the style row for its length, the speed. */
    private fun inputs(ids: IntArray, sid: Int, speed: Float): List<OnnxTensorData> {
        val x = LongArray(ids.size + 2)
        for (i in ids.indices) x[i + 1] = ids[i].toLong()
        val byteOffset = (sid.toLong() * maxTokens + ids.size) * styleWidth * 4
        val style = styles.read(byteOffset, styleWidth)
        return listOf(
            OnnxTensorData.Longs(x, longArrayOf(1, x.size.toLong())),
            OnnxTensorData.Floats(style, longArrayOf(1, styleWidth.toLong())),
            OnnxTensorData.Floats(floatArrayOf(speed), longArrayOf(1)),
        )
    }

    fun terminate() = session.terminate()

    override fun close() {
        try {
            session.close()
        } finally {
            styles.close()
        }
    }

    private class StyleTable(
        val bytes: Long,
        val read: (offset: Long, count: Int) -> FloatArray,
        val close: () -> Unit = {},
    )

    companion object {
        const val DEFAULT_SAMPLE_RATE = 24_000
        const val MAX_TOKENS = 510
        const val STYLE_WIDTH = 256

        /** Takes ownership of [file], including a failure to initialize the style table. */
        internal fun withStyleFile(
            session: OnnxSession,
            file: FileHandle,
            tokens: KokoroTokens,
            loadG2p: (british: Boolean) -> KokoroG2p,
        ): KokoroOnnx = try {
            val styles = StyleTable(file.size(), { offset, count ->
                val bytes = ByteArray(count * 4)
                if (file.read(offset, bytes, 0, bytes.size) != bytes.size) {
                    throw EOFException("Incomplete Kokoro voice style row")
                }
                bytes.littleEndianFloats()
            }, file::close)
            KokoroOnnx(session, styles, tokens, loadG2p)
        } catch (error: Throwable) {
            runCatching { file.close() }.exceptionOrNull()?.let(error::addSuppressed)
            throw error
        }
    }
}

/** Kokoro from an installed pack. Keep the table open so only the selected style rows are read. */
internal fun openKokoroOnnx(dir: Path, fs: FileSystem = systemFileSystem, numThreads: Int = 4): KokoroOnnx {
    val session = openOnnxSession((dir / "model.int8.onnx").toString(), numThreads)
    return try {
        val tokens = KokoroTokens(fs.read(dir / "tokens.txt") { readUtf8() })
        KokoroOnnx.withStyleFile(session, fs.openReadOnly(dir / "voices.bin"), tokens) { british ->
            KokoroG2p.load(dir, british, fs = fs)
        }
    } catch (error: Throwable) {
        runCatching { session.close() }.exceptionOrNull()?.let(error::addSuppressed)
        throw error
    }
}

/**
 * Splits [ids] into pieces of at most [limit] tokens (Kokoro's style table has one row per
 * length, 510 rows less the two padding zeros), cutting after the last space where it can.
 */
internal fun chunkIds(ids: IntArray, limit: Int, spaceId: Int?): List<IntArray> {
    if (ids.isEmpty()) return emptyList()
    val chunks = mutableListOf<IntArray>()
    var start = 0
    while (ids.size - start > limit) {
        var end = start + limit
        val lastSpace = (end - 1 downTo start + 1).firstOrNull { ids[it] == spaceId }
        if (lastSpace != null) end = lastSpace + 1
        chunks += ids.copyOfRange(start, end)
        start = end
    }
    chunks += ids.copyOfRange(start, ids.size)
    return chunks
}
