package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiFailure
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Reads the writer's ZIP with no code of the writer: names, methods, inflated bodies. */
internal class TestEpub(val bytes: ByteArray) {
    class Entry(val name: String, val method: Int, val body: ByteArray)

    val entries: List<Entry> = buildList {
        var at = 0
        fun le16(i: Int) = (bytes[i].toInt() and 255) or ((bytes[i + 1].toInt() and 255) shl 8)
        fun le32(i: Int) = le16(i) or (le16(i + 2) shl 16)
        while (le32(at) == 0x04034b50) {
            val method = le16(at + 8)
            val packed = le32(at + 18)
            val size = le32(at + 22)
            val nameLength = le16(at + 26)
            val extra = le16(at + 28)
            val start = at + 30 + nameLength + extra
            val name = bytes.copyOfRange(at + 30, at + 30 + nameLength).decodeToString()
            val raw = bytes.copyOfRange(start, start + packed)
            val body = if (method == 0) raw else inflate(raw)
            assertEquals(size, body.size, name)
            add(Entry(name, method, body))
            at = start + packed
        }
    }

    /** The count in the ZIP's closing record, which is what a reader goes by. */
    val directoryCount get() = (bytes[bytes.size - 12].toInt() and 255) or ((bytes[bytes.size - 11].toInt() and 255) shl 8)

    fun text(name: String) = entries.first { it.name == name }.body.decodeToString()
    val names get() = entries.map { it.name }
}

internal fun converted(input: ByteArray): MobiConversion.Converted = assertIs<MobiConversion.Converted>(convertMobi(input), "expected a conversion")

internal fun epub(input: ByteArray) = TestEpub(converted(input).epub)

// detail tells a guard from running out of memory, which also ends in a refusal on the JVM.
internal fun assertRefused(failure: MobiFailure, input: ByteArray, detail: String? = null) {
    val r = convertMobi(input)
    assertIs<MobiConversion.Failed>(r, "expected a refusal")
    assertEquals(failure, r.failure, r.detail)
    if (detail != null) assertContains(r.detail, detail)
}
