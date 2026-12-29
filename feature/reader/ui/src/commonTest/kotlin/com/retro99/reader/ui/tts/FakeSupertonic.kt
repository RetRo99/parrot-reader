package com.retro99.reader.ui.tts

/** Supertonic on fake sessions; every known code point c maps to id c + 1. */
internal class FakeSupertonic(unknown: Set<Char> = emptySet(), private val onVocoder: () -> Unit = {}) {
    val ids = mutableListOf<LongArray>()
    var closedSessions = 0
        private set
    private val indexer = ByteArray(65_536 * 4).also { bytes ->
        for (c in 0 until 65_536) {
            val v = if (c.toChar() in unknown) -1 else c + 1
            for (b in 0 until 4) bytes[c * 4 + b] = (v shr (8 * b)).toByte()
        }
    }
    private val voiceBin: ByteArray = run {
        val dims = longArrayOf(1, 1, 1, 1, 1, 1)
        val out = ByteArray(48 + 2 * 4)
        dims.forEachIndexed { i, d -> for (b in 0 until 8) out[i * 8 + b] = (d shr (8 * b)).toByte() }
        out
    }
    val tts = SupertonicOnnx(
        durationPredictor = session { inputs ->
            ids += (inputs[0] as OnnxTensorData.Longs).data
            OnnxTensorData.Floats(floatArrayOf(0.01f), longArrayOf(1))
        },
        textEncoder = session { OnnxTensorData.Floats(FloatArray(1), longArrayOf(1, 1)) },
        vectorEstimator = session { inputs -> inputs[0] as OnnxTensorData.Floats },
        vocoder = session { onVocoder(); OnnxTensorData.Floats(FloatArray(10) { 0.1f }, longArrayOf(1, 10)) },
        ttsJson = """{"ae": {"sample_rate": 1000, "base_chunk_size": 10}, "ttl": {"latent_dim": 1, "chunk_compress_factor": 1}}""",
        unicodeIndexer = indexer,
        voiceStyle = voiceBin,
    )

    fun texts(): List<String> = ids.map { chunk -> chunk.joinToString("") { (it - 1).toInt().toChar().toString() } }

    private fun session(answer: (List<OnnxTensorData>) -> OnnxTensorData.Floats) = object : OnnxSession {
        override val metadata: Map<String, String> = emptyMap()
        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats = answer(inputs)
        override fun close() {
            closedSessions++
        }
    }
}
