/*
 * Inference ported from g2p_en 2.1.0 (https://github.com/Kyubyong/g2p, g2p_en/g2p.py:
 * G2p.grucell, G2p.gru, G2p.encode, G2p.predict).
 * Copyright Kyubyong Park & Jongseok Kim. Licensed under the Apache License, Version 2.0;
 * see lib/g2p/licenses/g2p_en-LICENSE. Changes: rewritten in Kotlin with plain float
 * arrays; weights read from g2p_en.bin, which tools/g2p/fetch_data.py converts once from
 * the package's checkpoint20.npz (same values, same order).
 */
package com.retro99.g2p

import kotlin.math.exp
import kotlin.math.tanh

/**
 * The g2p_en neural model (a GRU encoder-decoder trained on CMUdict): spelling -> ARPAbet.
 * The front end's last resort, for words no dictionary or rule knows (mostly invented
 * names). About 0.83 M parameters; g2p_en.bin is 3.3 MB of float32.
 */
class G2pEnModel(bin: ByteArray) {
    private class Matrix(val rows: Int, val cols: Int, val values: FloatArray)

    private val arrays: List<Matrix>

    init {
        require(bin.size > 12 && bin.decodeToString(0, 4) == "G2PE") { "not a g2p_en.bin file" }
        var pos = 4
        fun int(): Int = (0 until 4).sumOf { (bin[pos + it].toInt() and 0xff) shl (8 * it) }.also { pos += 4 }
        require(int() == 1) { "unknown g2p_en.bin version" }
        val count = int()
        arrays = List(count) {
            val dims = List(int()) { int() }
            val values = FloatArray(dims.fold(1) { a, b -> a * b }) { Float.fromBits(int()) }
            Matrix(dims[0], dims.getOrElse(1) { 1 }, values)
        }
        require(arrays.size == 12) { "g2p_en.bin: 12 arrays expected" }
    }

    private val encEmb = arrays[0]
    private val enc = Gru(arrays[1], arrays[2], arrays[3], arrays[4])
    private val decEmb = arrays[5]
    private val dec = Gru(arrays[6], arrays[7], arrays[8], arrays[9])
    private val fcW = arrays[10]
    private val fcB = arrays[11]
    private val hidden = arrays[2].cols

    private inner class Gru(val wIh: Matrix, val wHh: Matrix, val bIh: Matrix, val bHh: Matrix) {
        fun cell(x: FloatArray, h: FloatArray): FloatArray {
            val ih = affine(wIh, x, bIh)
            val hh = affine(wHh, h, bHh)
            val n = hidden
            return FloatArray(n) { k ->
                val r = sigmoid(ih[k] + hh[k])
                val z = sigmoid(ih[n + k] + hh[n + k])
                val candidate = tanh(ih[2 * n + k] + r * hh[2 * n + k])
                (1f - z) * candidate + z * h[k]
            }
        }
    }

    private fun sigmoid(x: Float): Float = 1f / (1f + exp(-x))

    private fun affine(w: Matrix, x: FloatArray, b: Matrix): FloatArray = FloatArray(w.rows) { row ->
        var sum = 0f
        val offset = row * w.cols
        for (c in 0 until w.cols) sum += w.values[offset + c] * x[c]
        sum + b.values[row]
    }

    private fun row(m: Matrix, index: Int) = m.values.copyOfRange(index * m.cols, (index + 1) * m.cols)

    /** ARPAbet phones for a lowercase a-z [word]; other characters count as unknown. */
    fun predict(word: String): List<String> {
        var h = FloatArray(hidden)
        for (c in word) h = enc.cell(row(encEmb, if (c in 'a'..'z') c - 'a' + 3 else 1), h)
        h = enc.cell(row(encEmb, 2), h) // </s>
        var input = row(decEmb, 2) // <s>
        val out = ArrayList<String>()
        repeat(20) {
            h = dec.cell(input, h)
            val logits = affine(fcW, h, fcB)
            var best = 0
            for (i in logits.indices) if (logits[i] > logits[best]) best = i
            if (best == 3) return out // </s>
            out += PHONES[best]
            input = row(decEmb, best)
        }
        return out
    }

    private companion object {
        val PHONES = listOf("<pad>", "<unk>", "<s>", "</s>") + (
            "AA0 AA1 AA2 AE0 AE1 AE2 AH0 AH1 AH2 AO0 AO1 AO2 AW0 AW1 AW2 AY0 AY1 AY2 B CH D DH EH0 EH1 " +
                "EH2 ER0 ER1 ER2 EY0 EY1 EY2 F G HH IH0 IH1 IH2 IY0 IY1 IY2 JH K L M N NG OW0 OW1 OW2 " +
                "OY0 OY1 OY2 P R S SH T TH UH0 UH1 UH2 UW UW0 UW1 UW2 V W Y Z ZH"
            ).split(' ')
    }
}
