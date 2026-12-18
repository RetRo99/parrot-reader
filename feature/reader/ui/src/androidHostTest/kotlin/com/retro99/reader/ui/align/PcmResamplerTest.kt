package com.retro99.reader.ui.align

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PcmResamplerTest {

    private fun tone(hz: Double, rate: Int, seconds: Double) = FloatArray((rate * seconds).toInt()) { (0.5 * sin(2 * PI * hz * it / rate)).toFloat() }

    private fun rms(x: FloatArray, from: Int = 2000, to: Int = x.size - 2000): Double {
        var s = 0.0
        for (i in from until to) s += x[i] * x[i]
        return sqrt(s / (to - from))
    }

    private fun resample(input: FloatArray, rate: Int, chunk: Int): FloatArray {
        val r = PcmResampler(rate, 1)
        val out = ArrayList<Float>()
        var at = 0
        while (at < input.size) { val n = minOf(chunk, input.size - at); out += r.pushMono(input.copyOfRange(at, at + n)).toList(); at += n }
        out += r.finish().toList()
        return out.toFloatArray()
    }

    @Test
    fun `a 1 kHz tone from 44100 and from 48000 keeps its level and its length`() {
        for (rate in listOf(44_100, 48_000, 22_050)) {
            val out = resample(tone(1000.0, rate, 3.0), rate, 4096)
            assertEquals(48_000, out.size, "$rate")
            assertTrue(abs(rms(out) - 0.5 / sqrt(2.0)) < 0.01, "$rate: ${rms(out)}")
        }
    }

    @Test
    fun `the output frequency is the input frequency`() {
        val out = resample(tone(1000.0, 44_100, 2.0), 44_100, 1000)
        val expected = tone(1000.0, 16_000, 2.0)
        var worst = 0f
        for (i in 4000 until 28_000) worst = maxOf(worst, abs(out[i] - expected[i]))
        assertTrue(worst < 0.02f, "worst difference $worst")
    }

    @Test
    fun `a 12 kHz tone is above the new top frequency and does not fold into the speech band`() {
        val out = resample(tone(12_000.0, 48_000, 2.0), 48_000, 4096)
        assertTrue(rms(out) < 0.02, "alias level ${rms(out)}")
    }

    @Test
    fun `the output does not depend on how the input was cut`() {
        val input = tone(700.0, 44_100, 1.0) + tone(2300.0, 44_100, 1.0)
        assertContentEquals(resample(input, 44_100, 100_000), resample(input, 44_100, 777))
    }

    @Test
    fun `stereo is averaged to mono and 16 kHz passes through`() {
        val r = PcmResampler(16_000, 2)
        val out = r.push(shortArrayOf(1000, 3000, -2000, -4000))
        assertEquals(listOf(2000 / 32768f, -3000 / 32768f), out.toList())
        assertEquals(0, r.finish().size)
    }

    @Test
    fun `the output equals the exact windowed sinc sum for 22050 and 44100 and 48000 on noise`() {
        val noise = java.util.Random(7)
        for (rate in listOf(22_050, 44_100, 48_000)) {
            val input = FloatArray(rate) { noise.nextFloat() * 2f - 1f }
            val out = resample(input, rate, 1000)
            val cutoff = minOf(1.0, 16_000.0 / rate)
            val halfWidth = 8.0 / cutoff
            fun w(d: Double): Double {
                val x = d * cutoff
                return (if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)) * (0.5 + 0.5 * kotlin.math.cos(PI * x / 8.0))
            }
            var worst = 0.0
            for (n in listOf(0, 1, 2, 3, 5, 100, 999, 4000, 8000, 15_990, 15_999)) {
                val centre = n * rate / 16_000.0
                var acc = 0.0
                var weight = 0.0
                for (i in kotlin.math.ceil(centre - halfWidth).toLong()..kotlin.math.floor(centre + halfWidth).toLong()) {
                    val k = w(abs(i - centre))
                    weight += k
                    if (i in input.indices) acc += k * input[i.toInt()]
                }
                worst = maxOf(worst, abs(acc / weight - out[n]))
            }
            assertEquals(16_000, out.size, "$rate")
            assertTrue(worst < 1e-4, "$rate: worst difference $worst")
        }
    }

    @Test
    fun `ten minutes of 44100 Hz audio are resampled in under 0_4 seconds`() {
        val input = tone(700.0, 44_100, 600.0)
        // CPU time of this thread, best of three: wall time on a loaded build machine measures the machine, not the resampler. The bar is unchanged.
        val cpu = java.lang.management.ManagementFactory.getThreadMXBean()
        val runs = List(3) {
            val r = PcmResampler(44_100, 1)
            val started = cpu.currentThreadCpuTime
            var count = 0
            var at = 0
            while (at < input.size) { val n = minOf(8192, input.size - at); count += r.pushMono(input.copyOfRange(at, at + n)).size; at += n }
            count += r.finish().size
            assertEquals(9_600_000, count)
            (cpu.currentThreadCpuTime - started) / 1e9
        }
        val seconds = runs.min()
        assertTrue(seconds < 0.4, "best of three took $seconds s (runs $runs)")
    }
}
