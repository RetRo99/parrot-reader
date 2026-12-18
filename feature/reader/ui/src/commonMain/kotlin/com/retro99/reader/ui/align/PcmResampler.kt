package com.retro99.reader.ui.align

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Converts decoder output to what the speech model takes: interleaved 16-bit PCM of any channel count and
 * rate in, 16 kHz mono floats in [-1, 1] out. Chunks may be any size; the output does not depend on how the
 * input was cut. Resampling uses a Hann-windowed sinc (8 zero crossings each side) with its cutoff at the
 * lower of the two Nyquist rates, so a 44.1 or 48 kHz book does not fold its top octave into the speech band.
 */
internal class PcmResampler(private val inputRate: Int, private val channels: Int, private val outputRate: Int = AsrFeatures.SAMPLE_RATE) {
    private val ratio = inputRate.toDouble() / outputRate
    private val cutoff = minOf(1.0, outputRate.toDouble() / inputRate)
    private val halfWidth = ZERO_CROSSINGS / cutoff

    /** Mono input not yet consumed; [firstIndex] is the index of its first sample on the whole input. */
    private var pending = FloatArray(0)
    private var pendingSize = 0
    private var firstIndex = 0L
    private var nextOutput = 0L

    /** Samples fed so far, per channel. */
    private var fed = 0L

    fun push(pcm: ShortArray, count: Int = pcm.size): FloatArray {
        val frames = count / channels
        val mono = FloatArray(frames)
        for (f in 0 until frames) {
            var sum = 0
            for (c in 0 until channels) sum += pcm[f * channels + c]
            mono[f] = sum / (channels * 32768f)
        }
        return pushMono(mono)
    }

    fun pushMono(mono: FloatArray): FloatArray {
        if (inputRate == outputRate) { fed += mono.size; return mono }
        if (pendingSize + mono.size > pending.size) pending = pending.copyOf(maxOf(pending.size * 2, pendingSize + mono.size))
        mono.copyInto(pending, pendingSize)
        pendingSize += mono.size
        fed += mono.size
        return produce(final = false)
    }

    /** The output that needed samples past the end of the input, treated as silence. */
    fun finish(): FloatArray = if (inputRate == outputRate) FloatArray(0) else produce(final = true)

    /** The kernel (Hann-windowed sinc) for the distance 0 up to [halfWidth] input samples, [RESOLUTION] steps per sample: trig runs once, here. */
    private val kernel = FloatArray((halfWidth * RESOLUTION).toInt() + 2) { k ->
        val x = k.toDouble() / RESOLUTION * cutoff
        (if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)).times(0.5 + 0.5 * cos(PI * x / ZERO_CROSSINGS)).toFloat()
    }
    private var out = FloatArray(1024)

    /**
     * Polyphase tables for rates whose ratio has few phases (22050 -> 16000 is 320, 44100 is 160, 48000 is 1): output n sits at
     * input position n*[step]/[phases], so its integer part and its phase repeat; each phase's [taps] weights are made once and
     * normalised to sum 1. [phaseTable] is null for odd rates (more than [MAX_PHASES] phases), which use [produceInterpolated].
     */
    private val phases = outputRate / gcd(inputRate, outputRate)
    private val step = inputRate / gcd(inputRate, outputRate)
    private val reach = kotlin.math.ceil(halfWidth).toInt()
    private val taps = 2 * reach
    private val phaseTable: FloatArray? = if (phases > MAX_PHASES) null else FloatArray(phases * taps).also { table ->
        for (p in 0 until phases) {
            val frac = p.toDouble() / phases
            var sum = 0.0
            val w = DoubleArray(taps) { j ->
                val d = abs(j - reach + 1 - frac) // tap j is input q - reach + 1 + j
                (if (d >= halfWidth) 0.0 else kernelAt(d)).also { sum += it }
            }
            for (j in 0 until taps) table[p * taps + j] = (w[j] / sum).toFloat()
        }
    }

    private fun kernelAt(distance: Double): Double {
        val x = distance * cutoff
        return (if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)) * (0.5 + 0.5 * cos(PI * x / ZERO_CROSSINGS))
    }

    private fun produce(final: Boolean): FloatArray {
        val table = phaseTable ?: return produceInterpolated(final)
        var count = 0
        val last = firstIndex + pendingSize - 1
        while (true) {
            val pos = nextOutput * step
            val q = pos / phases
            val base = (pos % phases).toInt() * taps
            if (final) { if (pos > (fed - 1) * phases) break } else if (q + reach > last) break
            val from = q - reach + 1 - firstIndex // index in [pending] of tap 0
            var acc = 0f
            if (from >= 0 && from + taps <= pendingSize) {
                val src = pending
                val at = from.toInt()
                for (j in 0 until taps) acc += table[base + j] * src[at + j]
            } else {
                for (j in 0 until taps) { val i = from + j; if (i >= 0 && i < pendingSize) acc += table[base + j] * pending[i.toInt()] }
            }
            if (count == out.size) out = out.copyOf(out.size * 2)
            out[count++] = acc
            nextOutput++
        }
        val keepFrom = ((nextOutput * step) / phases - reach + 1).coerceAtLeast(firstIndex)
        val drop = (keepFrom - firstIndex).toInt().coerceAtMost(pendingSize)
        if (drop > 0) {
            pending.copyInto(pending, 0, drop, pendingSize)
            pendingSize -= drop
            firstIndex += drop
        }
        return out.copyOf(count)
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    private fun produceInterpolated(final: Boolean): FloatArray {
        var count = 0
        val lastInput = firstIndex + pendingSize - 1
        while (true) {
            val centre = nextOutput * ratio
            val needed = centre + halfWidth
            if (final) { if (centre > fed - 1) break } else if (needed > lastInput) break
            var acc = 0f
            var weight = 0f
            val from = kotlin.math.ceil(centre - halfWidth).toLong()
            val to = kotlin.math.floor(centre + halfWidth).toLong()
            for (i in from..to) {
                val d = kotlin.math.abs(i - centre) * RESOLUTION
                val k = d.toInt()
                val w = kernel[k] + (kernel[k + 1] - kernel[k]) * (d - k).toFloat()
                weight += w
                val at = i - firstIndex
                if (at in 0 until pendingSize) acc += w * pending[at.toInt()]
            }
            if (count == out.size) out = out.copyOf(out.size * 2)
            out[count++] = acc / weight
            nextOutput++
        }
        // Keep what the next output still reaches back to.
        val keepFrom = (kotlin.math.ceil(nextOutput * ratio - halfWidth).toLong()).coerceAtLeast(firstIndex)
        val drop = (keepFrom - firstIndex).toInt().coerceAtMost(pendingSize)
        if (drop > 0) {
            pending.copyInto(pending, 0, drop, pendingSize)
            pendingSize -= drop
            firstIndex += drop
        }
        return out.copyOf(count)
    }

    private companion object {
        const val ZERO_CROSSINGS = 8.0
        const val RESOLUTION = 256
        const val MAX_PHASES = 1024
    }
}
