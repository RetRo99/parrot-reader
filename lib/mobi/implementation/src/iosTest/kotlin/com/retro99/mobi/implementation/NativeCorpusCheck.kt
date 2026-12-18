@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiConversion
import kotlin.test.Test
import kotlin.time.TimeSource
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.RUSAGE_SELF
import platform.posix.getenv
import platform.posix.getrusage
import platform.posix.memcpy
import platform.posix.rusage

/**
 * The real books on Kotlin/Native, which stay out of the repository (MobiCorpusCheck is the JVM twin).
 * Does nothing unless MOBI_CORPUS_LIST names a text file with one book path per line; rows go to
 * the file MOBI_CORPUS_OUT names: name | EPUB SHA-256 or failure | bytes | time | peak. The simulator
 * passes only variables that start with SIMCTL_CHILD_, so run it as
 * `SIMCTL_CHILD_MOBI_CORPUS_LIST=... SIMCTL_CHILD_MOBI_CORPUS_OUT=... ./gradlew :lib:mobi:implementation:iosSimulatorArm64Test`.
 * Compare the hashes with MobiCorpusCheck's rows.txt.
 */
class NativeCorpusCheck {
    private fun bytes(path: String): ByteArray {
        val d = NSData.dataWithContentsOfFile(path) ?: error(path)
        val b = ByteArray(d.length.toInt())
        b.usePinned { memcpy(it.addressOf(0), d.bytes, d.length) }
        return b
    }

    private fun sha(b: ByteArray): String {
        val out = UByteArray(32)
        b.usePinned { i -> out.usePinned { o -> CC_SHA256(i.addressOf(0), b.size.convert(), o.addressOf(0)) } }
        return out.joinToString("") { it.toString(16).padStart(2, '0') }
    }

    private fun peakMiB(): Long = memScoped {
        val r = alloc<rusage>()
        getrusage(RUSAGE_SELF, r.ptr)
        r.ru_maxrss / (1L shl 20)
    }

    @Test
    fun hashes() {
        val listPath = getenv("MOBI_CORPUS_LIST")?.toKString() ?: return
        val outPath = getenv("MOBI_CORPUS_OUT")?.toKString() ?: return
        val list = NSString.stringWithContentsOfFile(listPath, NSUTF8StringEncoding, null)!!
        val rows = StringBuilder()
        for (path in list.lines().filter { it.isNotEmpty() }) {
            val input = bytes(path)
            val mark = TimeSource.Monotonic.markNow()
            val outcome = when (val r = convertMobi(input)) {
                is MobiConversion.Failed -> r.failure.name
                is MobiConversion.Converted -> sha(r.epub)
            }
            rows.append(path.substringAfterLast('/')).append(" | ").append(outcome).append(" | ").append(input.size)
                .append(" | ").append(mark.elapsedNow().inWholeMilliseconds).append(" ms | peak ").append(peakMiB()).append(" MiB\n")
            val text = rows.toString().encodeToByteArray()
            text.usePinned { NSData.create(bytes = it.addressOf(0), length = text.size.convert()).writeToFile(outPath, true) }
        }
    }
}
