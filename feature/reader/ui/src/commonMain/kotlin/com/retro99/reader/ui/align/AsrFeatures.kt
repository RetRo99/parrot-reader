package com.retro99.reader.ui.align

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Kaldi-style 80-bin log-mel features, as sherpa-onnx feeds NeMo CTC models: 16 kHz, 25 ms Hann
 * windows every 10 ms, pre-emphasis 0.97, 512-point FFT, Slaney mel bins, then each bin
 * normalised to zero mean and unit variance over the window. Returns [80][frames]. A port of
 * phase-a/Bench.java, which matched the Python reference on the Samsung.
 */
internal object AsrFeatures {
    const val SAMPLE_RATE = 16_000
    const val MELS = 80
    private const val NFFT = 512
    private const val WINDOW = 400
    private const val HOP = 160
    private const val BINS = NFFT / 2 + 1

    private fun hzToMel(f: Double): Double = if (f >= 1000) 15 + ln(f / 1000) / (ln(6.4) / 27) else f / (200.0 / 3)
    private fun melToHz(m: Double): Double = if (m >= 15) 1000 * exp(ln(6.4) / 27 * (m - 15)) else m * (200.0 / 3)

    private val filters: Array<FloatArray> by lazy {
        val edges = DoubleArray(MELS + 2)
        val low = hzToMel(0.0)
        val high = hzToMel(8000.0)
        for (i in edges.indices) edges[i] = melToHz(low + (high - low) * i / (MELS + 1))
        Array(MELS) { i ->
            FloatArray(BINS) { k ->
                val f = SAMPLE_RATE / 2.0 * k / (NFFT / 2)
                val up = (f - edges[i]) / (edges[i + 1] - edges[i])
                val down = (edges[i + 2] - f) / (edges[i + 2] - edges[i + 1])
                (max(0.0, min(up, down)) * 2.0 / (edges[i + 2] - edges[i])).toFloat()
            }
        }
    }
    private val hann = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1)) }
    private val cosTable = DoubleArray(NFFT / 2) { cos(-2 * PI * it / NFFT) }
    private val sinTable = DoubleArray(NFFT / 2) { sin(-2 * PI * it / NFFT) }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val t = re[i]; re[i] = re[j]; re[j] = t
                val u = im[i]; im[i] = im[j]; im[j] = u
            }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            val step = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val wr = cosTable[k * step]
                    val wi = sinTable[k * step]
                    val a = i + k
                    val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun reflect(index: Int, n: Int): Int {
        var i = if (index < 0) -index else index
        if (i >= n) i = 2 * (n - 1) - i
        return i
    }

    fun melFrames(samples: FloatArray): Array<FloatArray> {
        val n = samples.size
        val frames = (n + 80) / HOP
        val mel = Array(MELS) { FloatArray(frames) }
        if (n < 2 || frames == 0) return mel
        val re = DoubleArray(NFFT)
        val im = DoubleArray(NFFT)
        val frame = DoubleArray(WINDOW)
        val power = DoubleArray(BINS)
        val floor = exp(-24 * ln(2.0))
        for (f in 0 until frames) {
            val start = f * HOP - 120
            for (i in 0 until WINDOW) frame[i] = samples[reflect(start + i, n)] * 32768.0
            var previous = frame[0]
            for (i in 0 until WINDOW) {
                val current = frame[i]
                frame[i] = (current - 0.97 * previous) * hann[i]
                previous = current
            }
            re.fill(0.0); im.fill(0.0)
            frame.copyInto(re)
            fft(re, im)
            for (k in 0 until BINS) power[k] = re[k] * re[k] + im[k] * im[k]
            for (i in 0 until MELS) {
                var acc = 0.0
                val weights = filters[i]
                for (k in 0 until BINS) acc += weights[k] * power[k]
                mel[i][f] = ln(acc + floor).toFloat()
            }
        }
        for (i in 0 until MELS) {
            val row = mel[i]
            var mean = 0.0
            for (v in row) mean += v
            mean /= frames
            var variance = 0.0
            for (v in row) { val d = v - mean; variance += d * d }
            val sd = if (frames > 1) sqrt(variance / (frames - 1)) else 0.0
            for (f in 0 until frames) row[f] = ((row[f] - mean) / (sd + 1e-5)).toFloat()
        }
        return mel
    }
}
