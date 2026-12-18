package com.retro99.mobi.implementation

import com.fleeksoft.ksoup.Ksoup
import com.retro99.mobi.api.MobiConversion
import java.io.ByteArrayInputStream
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import org.xml.sax.ErrorHandler
import org.xml.sax.SAXParseException

/**
 * The real books, which stay out of the repository. Does nothing unless MOBI_CORPUS names their
 * folders (colon-separated) and MOBI_CORPUS_OUT a place for EPUBs and rows.txt. An EPUB beside a
 * book with the same base name is its publisher's, the oracle.
 */
class MobiCorpusCheck {
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun unzip(b: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(ByteArrayInputStream(b)).use { z ->
            while (true) { val e = z.nextEntry ?: break; put(e.name, z.readAllBytes()) }
        }
    }

    private fun xmlError(b: ByteArray): String? {
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
        }
        val p = f.newDocumentBuilder()
        p.setErrorHandler(object : ErrorHandler {
            override fun warning(e: SAXParseException) {}
            override fun error(e: SAXParseException) { throw e }
            override fun fatalError(e: SAXParseException) { throw e }
        })
        return try { p.parse(ByteArrayInputStream(b)); null } catch (e: Exception) { e.message }
    }

    private fun spineText(entries: Map<String, ByteArray>): String {
        val opfName = entries.keys.first { it.endsWith(".opf") }
        val opf = entries.getValue(opfName).decodeToString()
        val dir = opfName.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val ids = Regex("<item\\b[^>]*>").findAll(opf).associate { m ->
            Regex("\\bid=\"([^\"]*)\"").find(m.value)?.groupValues?.get(1).orEmpty() to Regex("\\bhref=\"([^\"]*)\"").find(m.value)?.groupValues?.get(1).orEmpty()
        }
        val text = StringBuilder()
        for (m in Regex("<itemref\\b[^>]*idref=\"([^\"]*)\"").findAll(opf)) {
            val path = dir + java.net.URLDecoder.decode(ids[m.groupValues[1]].orEmpty(), "UTF-8")
            entries[path]?.decodeToString()?.let { text.append(Ksoup.parse(it).body().text()).append(' ') }
        }
        return text.toString()
    }

    private fun words(s: String): Map<String, Int> {
        val m = HashMap<String, Int>()
        for (w in s.split(Regex("[\\s\\u00a0]+"))) if (w.isNotEmpty()) m[w] = (m[w] ?: 0) + 1
        return m
    }

    private fun oracleFound(oracle: Map<String, ByteArray>, out: String): Double {
        val a = words(spineText(oracle))
        val b = words(out)
        return a.entries.sumOf { (w, n) -> minOf(n, b[w] ?: 0).toLong() }.toDouble() / a.values.sumOf { it.toLong() }.coerceAtLeast(1)
    }

    private fun peakHeapMiB() = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP }.sumOf { it.peakUsage.used } / (1 shl 20)

    @Test
    fun `every real book converts`() {
        val folders = System.getenv("MOBI_CORPUS") ?: return
        val out = File(System.getenv("MOBI_CORPUS_OUT")).also { it.mkdirs() }
        val rows = File(out, "rows.txt").printWriter()
        val fuzz = File(out, "fuzz").also { it.mkdirs() }
        val fuzzRows = File(out, "fuzz-rows.txt").printWriter()
        val books = folders.split(':').flatMap { File(it).walkTopDown().filter { f -> f.isFile && f.extension.lowercase() in setOf("mobi", "azw3", "prc", "azw") }.toList() }.sortedBy { it.name }
        for (book in books) {
            val input = book.readBytes()
            ManagementFactory.getMemoryPoolMXBeans().forEach { it.resetPeakUsage() }
            val started = System.nanoTime()
            val r = convertMobi(input)
            val ms = (System.nanoTime() - started) / 1_000_000
            val row = LinkedHashMap<String, Any?>()
            row["file"] = book.name
            row["inMiB"] = "%.1f".format(input.size / 1048576.0)
            when (r) {
                is MobiConversion.Failed -> { row["failed"] = r.failure; row["detail"] = r.detail }
                is MobiConversion.Converted -> {
                    val peak = peakHeapMiB()
                    assertContentEquals(r.epub, (convertMobi(input) as MobiConversion.Converted).epub, book.name)
                    File(out, book.name + ".epub").writeBytes(r.epub)
                    val c = convertToEpub(input).report
                    val entries = unzip(r.epub)
                    val bad = entries.filter { (k, _) -> k.endsWith(".xhtml") || k.endsWith(".opf") || k.endsWith(".svg") }.mapNotNull { (k, v) -> xmlError(v)?.let { "$k: $it" } }
                    val text = spineText(entries)
                    val oracle = File(book.parentFile, book.nameWithoutExtension.removeSuffix("-kf8") + ".epub")
                    row += mapOf(
                        "format" to r.metadata.format, "ms" to ms, "peakHeapMiB" to peak, "outMiB" to "%.1f".format(r.epub.size / 1048576.0), "sha" to sha(r.epub),
                        "textRatio" to "%.4f".format(c.outChars.toDouble() / c.sourceChars.coerceAtLeast(1)),
                        "css" to entries.keys.count { it.endsWith(".css") }, "fonts" to entries.keys.count { it.endsWith(".ttf") || it.endsWith(".otf") }, "images" to entries.keys.count { it.substringAfterLast('.') in setOf("jpg", "png", "gif", "svg", "bmp") },
                        "imgMissing" to c.imagesMissing, "deadLinks" to c.deadLinks, "links" to c.links, "markup" to c.markup, "scanned" to c.scanned, "read" to c.budget.read, "output" to c.budget.output, "work" to c.budget.work, "formatting" to c.mostFormatting, "rootTags" to c.mostRootTags, "notWellFormed" to bad.size, "firstBad" to bad.firstOrNull()?.take(120),
                        "wordsOfOracle" to if (oracle.exists()) "%.4f".format(oracleFound(unzip(oracle.readBytes()), text)) else "-",
                        "charsToOracle" to if (oracle.exists()) "%.3f".format(collapsedLength(text).toDouble() / collapsedLength(spineText(unzip(oracle.readBytes())))) else "-",
                    )
                }
            }
            rows.println(row.entries.joinToString(" | ") { "${it.key}=${it.value}" })
            rows.flush()
            // Damaged copies of small books, for comparing failures and repairs across platforms.
            if (System.getenv("MOBI_CORPUS_NO_DAMAGE") == null && input.size < 900_000 && book.extension != "prc") for (seed in 0 until 8) {
                val rnd = java.util.Random(seed.toLong())
                val b = input.copyOf()
                repeat(1 + rnd.nextInt(40)) { b[rnd.nextInt(if (seed % 2 == 0) minOf(16384, b.size) else b.size)] = rnd.nextInt(256).toByte() }
                File(fuzz, book.name + ".$seed.bin").writeBytes(b)
                val outcome = when (val damaged = convertMobi(b)) {
                    is MobiConversion.Failed -> damaged.failure.name
                    is MobiConversion.Converted -> sha(damaged.epub)
                }
                fuzzRows.println(book.name + ".$seed.bin " + outcome)
            }
        }
        rows.close()
        fuzzRows.close()
    }
}
