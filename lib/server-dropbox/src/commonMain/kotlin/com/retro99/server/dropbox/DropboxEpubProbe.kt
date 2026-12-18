package com.retro99.server.dropbox

import com.retro99.epub.implementation.zip.RandomAccessSource
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.ZipFormatException
import kotlin.coroutines.cancellation.CancellationException

/** Reads bytes [first]..[last] of one Dropbox file. Throws [DropboxException]; returns exactly those bytes (fewer only at the end of the file). */
fun interface DropboxRangeReader {
    suspend fun read(first: Long, last: Long): ByteArray
}

/** Why a file is left alone for good (until its revision changes). Nothing here names a file. */
enum class DropboxProbeSkip { NotZip, Zip64, DirectoryOutsideTail, NoPackage, Protected, Broken }

sealed interface DropboxProbeResult {
    /** [cover] is a JPEG, PNG, GIF or WebP exactly as the EPUB stores it, or null. Everything here is the owner's. */
    class Found(val title: String?, val author: String?, val description: String?, val cover: ByteArray?) : DropboxProbeResult {
        override fun toString() = "Found"
    }

    class Skip(val reason: DropboxProbeSkip) : DropboxProbeResult {
        override fun toString() = "Skip($reason)"
    }
}

private class ProbeSkip(val reason: DropboxProbeSkip) : Exception(reason.name)

/**
 * Title, author, description and cover of an EPUB read through Range requests: the last [TAIL_BYTES] (zip end
 * record and central directory), then container.xml, the package document and the cover entry, each in one
 * small window. [requests] and [bytes] count what was asked, for the logs.
 */
class DropboxEpubProbe(private val size: Long, private val reader: DropboxRangeReader) {
    var requests = 0
        private set
    var bytes = 0L
        private set

    suspend fun read(): DropboxProbeResult = try {
        probe()
    } catch (e: CancellationException) {
        throw e
    } catch (e: DropboxException) {
        throw e
    } catch (e: ProbeSkip) {
        DropboxProbeResult.Skip(e.reason)
    } catch (_: ZipFormatException) {
        DropboxProbeResult.Skip(DropboxProbeSkip.NotZip)
    } catch (_: Exception) {
        DropboxProbeResult.Skip(DropboxProbeSkip.Broken)
    }

    private suspend fun probe(): DropboxProbeResult {
        if (size < MIN_ZIP) return DropboxProbeResult.Skip(DropboxProbeSkip.NotZip)
        val source = Source()
        if (hasZip64Locator(source.loadTail())) return DropboxProbeResult.Skip(DropboxProbeSkip.Zip64)
        val archive = ZipArchive.open(source)
        source.afterDirectory = true
        val container = archive.read(CONTAINER, MAX_XML)?.decodeToString().orEmpty()
        val opfPath = FULL_PATH.find(container)?.groupValues?.get(1)?.let(::unescape)
            ?: return DropboxProbeResult.Skip(DropboxProbeSkip.NoPackage)
        val opfEntry = archive.entries[opfPath] ?: return DropboxProbeResult.Skip(DropboxProbeSkip.NoPackage)
        if (opfEntry.flags and ENCRYPTED != 0) return DropboxProbeResult.Skip(DropboxProbeSkip.Protected)
        val opf = archive.read(opfPath, MAX_OPF)?.decodeToString()?.removePrefix("﻿")
            ?: return DropboxProbeResult.Skip(DropboxProbeSkip.NoPackage)

        val coverPath = coverHref(opf)?.let { resolve(opfPath, it) }
        val coverEntry = coverPath?.let { path -> candidates(path).firstNotNullOfOrNull { archive.entries[it] } }
        val cover = coverEntry?.takeIf { it.flags and ENCRYPTED == 0 }?.let { archive.read(it.name, MAX_COVER) }?.takeIf(::isPicture)
        return DropboxProbeResult.Found(
            title = text(opf, "title"),
            author = text(opf, "creator"),
            description = text(opf, "description")?.let { stripTags(it) }?.takeIf { it.isNotBlank() },
            cover = cover,
        )
    }

    /** The end of the file, then small windows. Before the directory is read, anything outside the tail ends the probe. */
    private inner class Source : RandomAccessSource {
        override val size get() = this@DropboxEpubProbe.size
        var afterDirectory = false
        private val pieces = mutableListOf<Pair<Long, ByteArray>>()

        suspend fun loadTail(): ByteArray {
            val start = maxOf(0L, size - TAIL_BYTES)
            return fetch(start, size - 1).also { pieces += start to it }
        }

        private suspend fun fetch(first: Long, last: Long): ByteArray {
            requests++
            val got = reader.read(first, last)
            bytes += got.size
            if (got.size.toLong() != last - first + 1) throw DropboxException.Http(206, "range")
            return got
        }

        override suspend fun readFully(position: Long, length: Int): ByteArray {
            if (length == 0) return ByteArray(0)
            val end = position + length
            for ((start, piece) in pieces) {
                if (position >= start && end <= start + piece.size) return piece.copyOfRange((position - start).toInt(), (end - start).toInt())
            }
            if (!afterDirectory) throw ProbeSkip(DropboxProbeSkip.DirectoryOutsideTail)
            if (end > size) throw ProbeSkip(DropboxProbeSkip.Broken)
            val last = minOf(size - 1, position + maxOf(length, WINDOW) - 1)
            val got = fetch(position, last)
            pieces += position to got
            return got.copyOfRange(0, length)
        }

        override fun close() = Unit
    }

    private companion object {
        // 64 KiB plus the end record: ZipArchive's widest search window for a zip with a comment is 65557 bytes.
        const val TAIL_BYTES = 64 * 1024L + 22
        const val WINDOW = 16 * 1024
        const val MIN_ZIP = 22L
        const val MAX_XML = 64L * 1024
        const val MAX_OPF = 2L * 1024 * 1024
        const val MAX_COVER = 5L * 1024 * 1024
        // Generous: real covers are a few thousand pixels a side. Over either limit the book keeps its text details.
        const val MAX_SIDE = 10_000L
        const val MAX_PIXELS = 50_000_000L
        const val ENCRYPTED = 1
        const val CONTAINER = "META-INF/container.xml"
        val FULL_PATH = Regex("""full-path\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val ITEM = Regex("""<(?:\w+:)?item\s[^>]*>""", RegexOption.IGNORE_CASE)
        val META = Regex("""<(?:\w+:)?meta\s[^>]*>""", RegexOption.IGNORE_CASE)
        val ATTRIBUTE = Regex("""([A-Za-z_:][-A-Za-z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)')""")

        /** The 20 bytes before the end record say "ZIP64 follows"; such a file is not read. */
        fun hasZip64Locator(tail: ByteArray): Boolean {
            val end = (tail.size - 22 downTo 0).firstOrNull { tail.int32(it) == 0x06054b50 } ?: return false
            return end >= 20 && tail.int32(end - 20) == 0x07064b50
        }

        fun ByteArray.int32(at: Int) =
            (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8) or
                ((this[at + 2].toInt() and 0xFF) shl 16) or ((this[at + 3].toInt() and 0xFF) shl 24)

        fun attributes(tag: String): Map<String, String> =
            ATTRIBUTE.findAll(tag).associate { it.groupValues[1].lowercase() to unescape(it.groupValues[2].ifEmpty { it.groupValues[3] }) }

        /** EPUB 3 `cover-image`, else the EPUB 2 `<meta name="cover">`, else a manifest item called cover. */
        fun coverHref(opf: String): String? {
            val items = ITEM.findAll(opf).map { attributes(it.value) }.toList()
            items.firstOrNull { "cover-image" in it["properties"].orEmpty().split(' ', '\t', '\n') }?.get("href")?.let { return it }
            val id = META.findAll(opf).map { attributes(it.value) }.firstOrNull { it["name"] == "cover" }?.get("content")
            items.firstOrNull { id != null && it["id"] == id }?.get("href")?.let { return it }
            return items.firstOrNull {
                it["id"]?.lowercase() in setOf("cover", "cover-image", "coverimage") && it["media-type"].orEmpty().startsWith("image/")
            }?.get("href")
        }

        fun text(opf: String, tag: String): String? =
            Regex("""<(?:[\w.-]+:)?$tag(?:\s[^>]*)?>(.*?)</(?:[\w.-]+:)?$tag\s*>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                .findAll(opf).map { unescape(it.groupValues[1].replace("<![CDATA[", "").replace("]]>", "")).trim() }
                .firstOrNull { it.isNotEmpty() }

        fun stripTags(html: String) = html.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()

        fun unescape(value: String): String = Regex("&(#x[0-9A-Fa-f]+|#\\d+|amp|lt|gt|quot|apos);").replace(value) {
            when (val code = it.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> {
                    val point = if (code[1] == 'x') code.drop(2).toIntOrNull(16) else code.drop(1).toIntOrNull()
                    if (point != null && point in 1..0x10FFFF) point.toChar().toString().takeIf { point < 0x10000 } ?: "" else ""
                }
            }
        }

        /** [href] from the package at [opfPath], as a path inside the zip. */
        fun resolve(opfPath: String, href: String): String {
            val clean = href.substringBefore('#').substringBefore('?')
            val parts = (opfPath.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() } + clean.split('/')).toMutableList()
            val out = mutableListOf<String>()
            for (part in parts) when (part) {
                "", "." -> Unit
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out += part
            }
            return out.joinToString("/")
        }

        /** The name as written, then percent-decoded: zips store `cover 1.jpg` while the package says `cover%201.jpg`. */
        fun candidates(path: String): List<String> = listOf(path, percentDecode(path)).distinct()

        fun percentDecode(value: String): String {
            val bytes = ArrayList<Byte>()
            var i = 0
            val raw = value.encodeToByteArray()
            while (i < raw.size) {
                val hex = if (raw[i] == '%'.code.toByte() && i + 2 < raw.size) raw.decodeToString(i + 1, i + 3).toIntOrNull(16) else null
                if (hex != null) { bytes += hex.toByte(); i += 3 } else { bytes += raw[i]; i++ }
            }
            return bytes.toByteArray().decodeToString()
        }

        /**
         * A JPEG, PNG, GIF or WebP whose own header can be read and declares a size a phone can decode: a small file can
         * claim billions of pixels, and a shared folder holds anyone's files. Unreadable headers count as refused.
         */
        fun isPicture(b: ByteArray): Boolean {
            val (w, h) = declaredSize(b) ?: return false
            return w in 1..MAX_SIDE && h in 1..MAX_SIDE && w * h <= MAX_PIXELS
        }

        private fun ByteArray.u(at: Int) = this[at].toLong() and 0xFF
        private fun ByteArray.be16(at: Int) = (u(at) shl 8) or u(at + 1)
        private fun ByteArray.le16(at: Int) = u(at) or (u(at + 1) shl 8)
        private fun ByteArray.le24(at: Int) = le16(at) or (u(at + 2) shl 16)

        private fun declaredSize(b: ByteArray): Pair<Long, Long>? = when {
            b.size >= 24 && b.u(0) == 0x89L && b.decodeToString(1, 4) == "PNG" && b.decodeToString(12, 16) == "IHDR" ->
                ((b.be16(16) shl 16) or b.be16(18)) to ((b.be16(20) shl 16) or b.be16(22))
            b.size >= 4 && b.u(0) == 0xFFL && b.u(1) == 0xD8L -> jpegSize(b)
            b.size >= 10 && b.decodeToString(0, 4) == "GIF8" -> b.le16(6) to b.le16(8)
            b.size >= 30 && b.decodeToString(0, 4) == "RIFF" && b.decodeToString(8, 12) == "WEBP" -> when (b.decodeToString(12, 16)) {
                "VP8X" -> (b.le24(24) + 1) to (b.le24(27) + 1)
                "VP8L" -> if (b.u(20) == 0x2FL) {
                    val bits = b.le16(21) or (b.le16(23) shl 16)
                    ((bits and 0x3FFF) + 1) to (((bits shr 14) and 0x3FFF) + 1)
                } else null
                "VP8 " -> if (b.u(23) == 0x9DL && b.u(24) == 0x01L && b.u(25) == 0x2AL) (b.le16(26) and 0x3FFF) to (b.le16(28) and 0x3FFF) else null
                else -> null
            }
            else -> null
        }

        /** Walks the segments to the first frame header (SOF); anything cut off or out of order gives null. */
        private fun jpegSize(b: ByteArray): Pair<Long, Long>? {
            var i = 2
            while (i + 3 < b.size) {
                if (b.u(i) != 0xFFL) return null
                val marker = b.u(i + 1).toInt()
                when {
                    marker == 0xFF -> i++
                    marker == 0x01 || marker in 0xD0..0xD9 -> i += 2
                    marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC ->
                        return if (i + 8 < b.size) b.be16(i + 7) to b.be16(i + 5) else null
                    else -> {
                        val length = b.be16(i + 2)
                        if (length < 2) return null
                        i += 2 + length.toInt()
                    }
                }
            }
            return null
        }
    }
}
