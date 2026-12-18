package com.retro99.epub.implementation.narration

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import com.retro99.epub.implementation.EpubPackage
import com.retro99.epub.implementation.text.MarkupToken
import com.retro99.epub.implementation.text.scanMarkup
import java.io.File
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** One audio file to bundle: [href] is its path inside the EPUB relative to the package folder (`audio/01.mp3`). */
class NarrationTrack(val file: File, val href: String, val mediaType: String, val durationMs: Long)

/**
 * When one unit is read: [trackIndex] into the tracks list, times in that track. A sentence read across the end of one
 * file and the start of the next has the part in the next file as [tail]; both parts become clips of the same text.
 */
class UnitTime(val trackIndex: Int, val beginMs: Long, val endMs: Long, val tail: UnitTime? = null)

class ChapterResult(val path: String, val units: Int, val timed: Int)

class BuildResult(val unitsTotal: Int, val unitsTimed: Int, val chapters: List<ChapterResult>)

/**
 * Turns the plain EPUB [source] into the narrated EPUB 3 [output]. Linear XHTML chapters get
 * sentence spans ([wrapSentences] with [split]); [timing] is called once with every chapter's units
 * and answers, per chapter and unit, when it is read (null: not narrated). Chapters with at least
 * one timed unit get a SMIL overlay; a non-null [title] becomes the book's title. The chapter text is read and written as UTF-8.
 *
 * Memory: the units' text is held only while [timing] runs; the chapters are wrapped again one at a time as they are
 * written, so no copy of the book's markup is kept. The output goes to `<output>.tmp` and replaces [output] only when complete;
 * on any failure or cancellation the temp file is deleted.
 */
fun buildNarratedEpub(
    source: File,
    output: File,
    tracks: List<NarrationTrack>,
    split: (String) -> List<IntRange>,
    timing: (chapters: List<List<NarrationUnit>>) -> List<List<UnitTime?>>,
    title: String? = null,
    openOutput: (File) -> OutputStream = { it.outputStream() },
    move: (from: File, to: File) -> Unit = { from, to -> Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) },
): BuildResult {
    val tmp = File(output.path + ".tmp")
    try {
        val result = ZipFile(source).use { zip -> writeNarrated(zip, tmp, tracks, split, timing, title, openOutput) }
        move(tmp, output) // atomic and replacing: a failed move leaves the earlier output as it was
        return result
    } finally {
        tmp.delete()
    }
}

private class Span(val track: Int, val beginMs: Long, val endMs: Long)

private fun writeNarrated(
    zip: ZipFile,
    tmp: File,
    tracks: List<NarrationTrack>,
    split: (String) -> List<IntRange>,
    timing: (chapters: List<List<NarrationUnit>>) -> List<List<UnitTime?>>,
    title: String?,
    openOutput: (File) -> OutputStream,
): BuildResult {
    val (opf, packagePath, chapters) = readPackage(zip)
    val opfDir = packagePath.substringBeforeLast('/', "")
    val prefix = if (opfDir.isEmpty()) "" else "$opfDir/"
    fun text(name: String) = zipText(zip, name)

    // Pass 1: the units' text, for [timing] only; what it keeps afterwards is the first id and unit count of each chapter.
    val firstNumber = IntArray(chapters.size)
    val unitCount = IntArray(chapters.size)
    val times = run {
        var next = 1
        val units = chapters.mapIndexed { i, item ->
            firstNumber[i] = next
            wrapSentences(text(item.path)!!, next) { split(it) }.units.also { unitCount[i] = it.size; next += it.size }
        }
        timing(units)
    }
    require(times.size == chapters.size) { "timing answered ${times.size} chapters for ${chapters.size}" }
    chapters.forEachIndexed { i, item -> require(times[i].size == unitCount[i]) { "timing answered ${times[i].size} units for ${unitCount[i]} in ${item.path}" } }

    // The last clip of each track runs to the end of the track; no clip passes it.
    val lastEnd = HashMap<Int, Long>()
    times.forEach { chapter -> chapter.filterNotNull().forEach { t -> generateSequence(t) { it.tail }.forEach { p -> lastEnd[p.trackIndex] = maxOf(lastEnd[p.trackIndex] ?: 0L, p.endMs) } } }
    fun spans(t: UnitTime): List<Span> = generateSequence(t) { it.tail }.map { p ->
        val track = tracks[p.trackIndex]
        val end = if (p.endMs == lastEnd[p.trackIndex]) track.durationMs else minOf(p.endMs, track.durationMs)
        Span(p.trackIndex, minOf(p.beginMs, end), end)
    }.toList()

    val overlays = LinkedHashMap<String, String>()
    val smilItems = mutableListOf<SmilItem>()
    val results = mutableListOf<ChapterResult>()
    val timedChapters = BooleanArray(chapters.size)
    chapters.forEachIndexed { i, item ->
        val timed = times[i].filterNotNull()
        results += ChapterResult(item.path, unitCount[i], timed.size)
        if (timed.isEmpty()) return@forEachIndexed
        timedChapters[i] = true
        overlays[item.id] = "pa-smil-${i + 1}"
        smilItems += SmilItem("pa-smil-${i + 1}", encodePath("smil/pa-${i + 1}.smil"), timed.sumOf { t -> spans(t).sumOf { it.endMs - it.beginMs } })
    }
    val audioItems = tracks.mapIndexed { i, t -> AudioItem("pa-audio-${i + 1}", encodePath(t.href), t.mediaType) }
    val newOpf = rewritePackage(opf, overlays, smilItems, audioItems, tracks.sumOf { it.durationMs }, title)
    val smilNames = chapters.indices.filter { timedChapters[it] }.associate { prefix + "smil/pa-${it + 1}.smil" to it }
    val chapterIndex = chapters.withIndex().associate { it.value.path to it.index }
    val audioEntries = tracks.associateBy { prefix + it.href }
    val smilFolder = if (opfDir.isEmpty()) "smil" else "$opfDir/smil"

    // Pass 2: one chapter at a time, straight into the archive.
    ZipOutputStream(openOutput(tmp).buffered()).use { out ->
        val mime = zip.getEntry("mimetype")?.let { zip.getInputStream(it).use { s -> s.readBytes() } } ?: "application/epub+zip".encodeToByteArray()
        putStored(out, "mimetype", mime.size.toLong(), CRC32().apply { update(mime) }.value) { it.write(mime) }
        for (entry in zip.entries()) {
            if (entry.name == "mimetype" || entry.name == packagePath || entry.name in smilNames || entry.name in audioEntries) continue
            val i = chapterIndex[entry.name]
            if (i != null && timedChapters[i]) {
                val wrapped = wrapSentences(text(entry.name)!!, firstNumber[i]) { split(it) }
                out.putNextEntry(ZipEntry(entry.name))
                out.write(wrapped.xhtml.encodeToByteArray())
                out.closeEntry()
                val placed = wrapped.units.indices.flatMap { u -> times[i][u]?.let { t -> spans(t).map { wrapped.units[u].id to it } }.orEmpty() }
                    .sortedWith(compareBy({ it.second.track }, { it.second.beginMs }))
                val clips = placed.map { (id, s) -> OverlayClip(id, "../" + encodePath(tracks[s.track].href), s.beginMs, s.endMs) }
                out.putNextEntry(ZipEntry(prefix + "smil/pa-${i + 1}.smil"))
                out.write(smilFor(encodePath(relativePath(smilFolder, entry.name)), clips).encodeToByteArray())
                out.closeEntry()
            } else if (entry.method == ZipEntry.STORED) {
                putStored(out, entry.name, entry.size, entry.crc) { o -> zip.getInputStream(entry).use { it.copyTo(o) } }
            } else {
                out.putNextEntry(ZipEntry(entry.name))
                if (!entry.isDirectory) zip.getInputStream(entry).use { it.copyTo(out) }
                out.closeEntry()
            }
        }
        audioEntries.forEach { (name, track) ->
            val crc = CRC32()
            track.file.inputStream().use { s -> val buf = ByteArray(65536); while (true) { val n = s.read(buf); if (n < 0) break; crc.update(buf, 0, n) } }
            putStored(out, name, track.file.length(), crc.value) { o -> track.file.inputStream().use { it.copyTo(o) } }
        }
        out.putNextEntry(ZipEntry(packagePath))
        out.write(newOpf.encodeToByteArray())
        out.closeEntry()
    }
    return BuildResult(results.sumOf { it.units }, results.sumOf { it.timed }, results)
}

/** The words of [source]'s text in reading order, as [buildNarratedEpub] sees them (units split on whitespace): what the early "same book?" check compares with. */
fun narrationBookWords(source: File, split: (String) -> List<IntRange>): List<String> = ZipFile(source).use { zip ->
    var next = 1
    readPackage(zip).chapters.flatMap { item ->
        wrapSentences(zipText(zip, item.path)!!, next) { split(it) }.also { next += it.units.size }.units
    }.flatMap { unit -> unit.text.split(Regex("\\s+")).filter { it.isNotEmpty() } }
}

/** The text of the first `dc:language` of [source] (`en`, `en-GB`), or null when it names none. */
fun narrationBookLanguage(source: File): String? = ZipFile(source).use { zip ->
    Regex("""<dc:language\b[^>]*>\s*([^<\s]+)\s*<""").find(readPackage(zip).opf)?.groupValues?.get(1)
}

private fun zipText(zip: ZipFile, name: String) = zip.getEntry(name)?.let { zip.getInputStream(it).use { s -> s.readBytes() }.decodeToString() }

private data class PackageRead(val opf: String, val packagePath: String, val chapters: List<com.retro99.epub.implementation.ManifestItem>)

/** The package document and the linear XHTML chapters of [zip] in reading order. */
private fun readPackage(zip: ZipFile): PackageRead {
    val container = requireNotNull(zipText(zip, "META-INF/container.xml")) { "No META-INF/container.xml" }
    var opfPath: String? = null
    scanMarkup(container) { t -> if (opfPath == null && t is MarkupToken.StartTag && t.name == "rootfile") opfPath = t.attributes["full-path"] }
    val packagePath = requireNotNull(opfPath) { "No rootfile" }
    val opf = requireNotNull(zipText(zip, packagePath)) { "Missing $packagePath" }
    val pkg = EpubPackage.parse(opf, packagePath)
    return PackageRead(opf, packagePath, pkg.readingOrder.filter { it.mediaType == "application/xhtml+xml" && zip.getEntry(it.path) != null }.distinctBy { it.path })
}

private fun putStored(out: ZipOutputStream, name: String, size: Long, crc: Long, write: (ZipOutputStream) -> Unit) {
    val e = ZipEntry(name)
    e.method = ZipEntry.STORED
    e.size = size
    e.compressedSize = size
    e.crc = crc
    out.putNextEntry(e)
    write(out)
    out.closeEntry()
}

/** [path] seen from the folder [fromDir] (both archive paths with `/`). */
private fun relativePath(fromDir: String, path: String): String {
    val from = fromDir.split('/').filter { it.isNotEmpty() }
    val to = path.split('/')
    var common = 0
    while (common < from.size && common < to.size - 1 && from[common] == to[common]) common++
    return (List(from.size - common) { ".." } + to.drop(common)).joinToString("/")
}

private fun encodePath(path: String): String = buildString {
    path.encodeToByteArray().forEach { b ->
        val c = (b.toInt() and 0xff).toChar()
        if (b >= 0 && (c.isLetterOrDigit() || c in "-._~/")) append(c) else append('%').append("%02X".format(b.toInt() and 0xff))
    }
}
