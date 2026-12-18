// MOBI6 and KF8 reading. Ported from foliate-js mobi.js; MIT, Copyright (c) 2022 John Factotum
// (full notice in Mobi.kt).
package com.retro99.mobi.implementation

import com.fleeksoft.ksoup.nodes.Element
import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiFormat
import com.retro99.mobi.api.MobiLimits
import kotlin.coroutines.cancellation.CancellationException

internal class TocEntry(val label: String, var href: String, val children: MutableList<TocEntry> = mutableListOf())

internal class Section(val file: String, var xhtml: String, val linear: Boolean, val svg: Boolean)

/** Part of an array: a picture stays where it is in the input, not a second copy. */
internal class Slice(val bytes: ByteArray, val from: Int, val to: Int) {
    val size get() = to - from
    operator fun get(i: Int): Byte = bytes[from + i]
    fun ascii(n: Int) = bytes.ascii(from, n)
}

internal class Resource(val path: String, val mime: String, val data: Slice)

internal class Report(val budget: Budget = Budget()) {
    var kind = MobiFormat.Mobi6
    var compression = ""
    var fellBack = false
    var sourceChars = 0L
    var markup = 0L // what the parser built, in book text, metadata and labels
    var scanned = 0L // what the reading before the parser counted
    var mostFormatting = 0 // of the parser's list of open formatting elements
    var mostRootTags = 0
    var outChars = 0L
    var links = 0
    var deadLinks = 0
    var imagesReferenced = 0
    var imagesMissing = 0
    var fontsDropped = 0
    var removedElements = 0
    var hasCover = false
    var fallbackToc = false
}

internal class Book(
    val meta: Meta,
    val sections: MutableList<Section>,
    val resources: MutableList<Resource>,
    var toc: List<TocEntry>,
    var cover: String?,
)

internal class Meta(
    val identifier: String,
    val title: String,
    val creators: List<String>,
    val language: String,
    val publisher: String?,
    val description: String?,
    val subjects: List<String>,
    val date: String?,
    val rights: String?,
)

private fun sniff(b: Slice): Pair<String, String>? = when {
    b.size > 3 && b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() -> "jpg" to "image/jpeg"
    b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "png" to "image/png"
    b.size > 6 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() -> "gif" to "image/gif"
    b.size > 2 && b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte() -> "bmp" to "image/bmp"
    b.size > 4 && b[0] == 0.toByte() && b[1] == 1.toByte() && b[2] == 0.toByte() && b[3] == 0.toByte() -> "ttf" to "font/ttf"
    b.size > 4 && b.ascii(4) == "true" -> "ttf" to "font/ttf"
    b.size > 4 && b.ascii(4) == "OTTO" -> "otf" to "font/otf"
    b.size > 4 && b.ascii(4) == "wOFF" -> "woff" to "font/woff"
    else -> null
}

/** Text of the OPF: each character can become `&quot;`, each held as two bytes. */
private fun Report.opfText(s: String) { budget.output(12L * s.length) }

/** A row of the contents, charged as it will stand in the nav. Returns [label] for the caller to read. */
private fun Report.row(label: String, href: String): String {
    budget.output(12L * (label.length + href.length + 32))
    return label
}

internal fun meta(part: Part, input: ByteArray, report: Report): Meta {
    fun unescape(s: String?): String? = s?.let { report.opfText(it); parseHtml(it, report).text() }
    val h = part.header
    val e = h.exth
    // Same bytes, same identifier: part of keeping the EPUB deterministic.
    val id = crc32(input).toString(16) + "-" + input.size.toString(16) + "-" + h.uid.toString(16)
    return Meta(
        identifier = "urn:mobi:$id",
        title = unescape(e?.title ?: part.decode(h.title))?.take(MobiLimits.MAX_TITLE_CHARS)?.takeIf { esc(it).isNotBlank() } ?: "Untitled",
        creators = e?.creators.orEmpty().mapNotNull { unescape(it) },
        language = e?.languages?.firstOrNull() ?: h.language ?: "und",
        publisher = unescape(e?.publisher),
        description = unescape(e?.description),
        subjects = e?.subjects.orEmpty().mapNotNull { unescape(it) },
        date = e?.date,
        rights = unescape(e?.rights),
    )
}

private fun isCssSpace(c: Char) = c == ' ' || c in '\t'..'\r'

private fun holdsEmptyUrl(css: String, from: Int, to: Int): Boolean {
    // Looked for inside [from, to) only: a search to the end of the CSS, per empty block, is quadratic.
    var u = from
    while (u < to) {
        if (!css.startsWith("url(", u)) { u++; continue }
        var i = u + 4
        for (quoteOrSpace in 0..2) {
            while (i < to && isCssSpace(css[i])) i++
            if (quoteOrSpace < 2 && i < to && (css[i] == '"' || css[i] == '\'')) i++
        }
        if (i < to && css[i] == ')') return true
        u += 4
    }
    return false
}

/**
 * A font that would not decode leaves url(), which swallows the CSS after it, so its @font-face
 * goes. By hand: a regex tries each `@font-face{` up to the end of the text, quadratic on many.
 */
private fun dropFontFacesWithoutFile(css: String): String {
    val out = StringBuilder()
    var kept = 0
    var from = 0
    while (true) {
        val start = css.indexOf("@font-face", from)
        if (start < 0) break
        var open = start + 10
        while (open < css.length && isCssSpace(css[open])) open++
        if (open == css.length) break
        if (css[open] != '{') { from = open; continue }
        val close = css.indexOf('}', open)
        if (close < 0) break
        if (holdsEmptyUrl(css, open, close)) { out.append(css, kept, start); kept = close + 1 }
        from = close + 1
    }
    return if (kept == 0) css else out.append(css, kept, css.length).toString()
}

private class Resources(val part: Part, val report: Report) {
    val list = mutableListOf<Resource>()
    private val byIndex = HashMap<Int, String?>()

    /** Path under OEBPS of resource [index], or null. */
    fun image(index: Int): String? {
        // A null is kept too: a font that would not decode must not be inflated again per reference.
        if (byIndex.containsKey(index)) return byIndex[index]
        val raw = part.resource(index)
        val kind = raw?.let { sniff(it) }
        var path: String? = null
        if (raw == null) report.fontsDropped++
        else if (kind != null) {
            path = "res/r" + index.toString().padStart(5, '0') + "." + kind.first
            report.budget.output(raw.size.toLong())
            list += Resource(path, kind.second, raw)
        }
        byIndex[index] = path
        return path
    }

    fun cover(): String? {
        val e = part.header.exth ?: return null
        val offset = if (e.coverOffset < NONE) e.coverOffset else if (e.thumbnailOffset < NONE) e.thumbnailOffset else return null
        return image(offset.toInt())
    }
}

private fun fileName(i: Int) = "s" + (i + 1).toString().padStart(4, '0') + ".xhtml"

private fun lower(b: Byte): Int { val c = b.toInt() and 255; return if (c in 65..90) c + 32 else c }

private fun indexOfWord(a: ByteArray, word: String, from: Int): Int {
    val w = word.encodeToByteArray()
    var i = from
    outer@ while (i <= a.size - w.size) {
        for (j in w.indices) if (lower(a[i + j]) != w[j].toInt()) { i++; continue@outer }
        return i
    }
    return -1
}

private fun insideTag(a: ByteArray, at: Int): Int {
    var i = at - 1
    val stop = maxOf(0, at - 4096)
    while (i >= stop) {
        val c = a[i].toInt()
        if (c == '>'.code) return -1
        if (c == '<'.code) return i
        i--
    }
    return -1
}

/** Byte ranges of the `<mbp:pagebreak>` tags. */
private fun pagebreaks(a: ByteArray): List<IntRange> {
    val out = ArrayList<IntRange>()
    var close = -1 // the first `>` from the last search on, kept so that many breaks share one scan
    var i = indexOfWord(a, "pagebreak", 0)
    while (i >= 0) {
        var s = i
        if (s >= 4 && indexOfWord(a.copyOfRange(s - 4, s), "mbp:", 0) == 0) s -= 4
        while (s > 0 && a[s - 1].toInt().toChar().isWhitespace()) s--
        if (s > 0 && a[s - 1].toInt() == '<'.code) {
            if (close < i) {
                close = i
                while (close < a.size && a[close].toInt() != '>'.code) close++
            }
            if (close < a.size) out += (s - 1)..close
            if (out.size >= MobiLimits.MAX_EPUB_FILES) tooLarge("Over ${MobiLimits.MAX_EPUB_FILES} sections")
        }
        i = indexOfWord(a, "pagebreak", i + 9)
    }
    return out
}

private fun fileposList(a: ByteArray): List<Int> {
    val out = HashSet<Int>()
    var scanned = 0
    var bracket = -1 // the last `<` or `>` before i: insideTag, in one pass over the text
    var i = indexOfWord(a, "filepos=", 0)
    while (i >= 0) {
        while (scanned < i) {
            val c = a[scanned].toInt()
            if (c == '<'.code || c == '>'.code) bracket = scanned
            scanned++
        }
        var p = i + 8
        if (p < a.size && (a[p].toInt() == '"'.code || a[p].toInt() == '\''.code)) p++
        var n = 0L
        val s = p
        while (p < a.size && a[p].toInt() in 48..57 && n < Int.MAX_VALUE) n = n * 10 + (a[p++].toInt() - 48)
        if (p > s && n < a.size && bracket >= 0 && i - bracket <= 4096 && a[bracket].toInt() == '<'.code) {
            out += n.toInt()
            if (out.size > MobiLimits.MAX_FILEPOS_TARGETS) tooLarge("Over ${MobiLimits.MAX_FILEPOS_TARGETS} filepos targets")
        }
        i = indexOfWord(a, "filepos=", i + 8)
    }
    return out.sorted()
}

private fun indent(a: Element): Double {
    var x = 0.0
    var el: Element? = a
    while (el != null) {
        val parent = el.parent()
        if (parent != null) {
            if (parent.tagName() == "p") x += 1.5 else if (parent.tagName() == "blockquote") x += 2.0
        }
        el = parent
    }
    return x
}

private fun withoutTags(s: String): String = buildString {
    var i = 0
    while (i < s.length) {
        val open = s.indexOf('<', i)
        val close = if (open < 0) -1 else s.indexOf('>', open)
        if (close < 0) { append(s, i, s.length); break }
        append(s, i, open)
        i = close + 1
    }
}

/** The inside of the first h1 to h3. By hand: a regex is quadratic on many `<h1 ` that never close. */
private fun firstHeading(html: String, report: Report): String? {
    fun level(at: Int, c: Int) = at + c < html.length && html[at + c] in '1'..'3'
    var open = html.indexOf("<h", 0, ignoreCase = true)
    while (open >= 0 && !level(open, 2)) open = html.indexOf("<h", open + 2, ignoreCase = true)
    if (open < 0) return null
    val inside = html.indexOf('>', open) + 1
    if (inside == 0) return null
    var close = html.indexOf("</h", inside, ignoreCase = true)
    while (close >= 0 && !(level(close, 3) && html.getOrNull(close + 4) == '>')) close = html.indexOf("</h", close + 3, ignoreCase = true)
    if (close < 0) return null
    return parseHtml(withoutTags(html.substring(inside, close)), report).text().trim().takeIf { it.isNotEmpty() }
}

internal fun readMobi6(part: Part, input: ByteArray, report: Report): Book {
    val bytes = part.allText()
    val breaks = pagebreaks(bytes)
    val starts = listOf(0) + breaks.map { it.first }
    val ends = starts.drop(1) + bytes.size
    val filepos = fileposList(bytes)
    val res = Resources(part, report)
    val meta = meta(part, input, report)

    fun sectionOf(pos: Int): Int {
        // Last section starting at or before pos.
        var lo = 0; var hi = starts.size - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (starts[m] <= pos) lo = m else hi = m - 1 }
        return lo
    }
    fun target(pos: Int) = fileName(sectionOf(pos)) + "#filepos" + pos

    val rewrite: (Element) -> Unit = { el ->
        val fp = el.attr("filepos")
        if (fp.isNotEmpty()) {
            val pos = fp.toLongOrNull()
            if (pos != null && pos < bytes.size) el.attr("href", target(pos.toInt()))
            el.removeAttr("filepos")
        }
        val rec = el.attr("recindex")
        if (rec.isNotEmpty()) {
            report.imagesReferenced++
            val path = rec.toIntOrNull()?.let { res.image(it - 1) }
            if (path != null) el.attr("src", path) else { report.imagesMissing++; el.removeAttr("src") }
            el.removeAttr("recindex")
        }
    }

    val sections = ArrayList<Section>()
    var tocSection = -1
    var toc = ArrayList<TocEntry>()
    val titles = ArrayList<String?>()
    var fp = 0
    for (i in starts.indices) {
        report.budget.check()
        val start = starts[i]; val end = ends[i]
        checkSectionSize((end - start).toLong())
        while (fp < filepos.size && filepos[fp] < start) fp++
        val b = Bytes(end - start + 256)
        // Starts after the pagebreak tag, which opens every section but the first.
        var at = if (i > 0) breaks[i - 1].last + 1 else start
        while (fp < filepos.size && filepos[fp] < end) {
            val p0 = filepos[fp++]
            // An anchor must not land inside a tag.
            val p = maxOf(at, insideTag(bytes, p0).let { if (it >= 0) it else p0 })
            b.add(bytes, at, p)
            at = p
            b.add("<a id=\"filepos$p0\"></a>".encodeToByteArray())
        }
        b.add(bytes, at, end)
        val html = part.decode(b.toByteArray())
        report.sourceChars += visibleChars(html)
        val doc = parseSection(html, report)

        if (i == 0) for (ref in doc.select("reference")) {
            if (ref.attr("type").split(Regex("\\s+")).any { it.lowercase() == "toc" }) {
                ref.attr("filepos").toLongOrNull()?.let { if (it < bytes.size) tocSection = sectionOf(it.toInt()) }
            }
        }
        if (i == tocSection) {
            var lastItem: TocEntry? = null
            var lastLevel = 0
            var lastIndent = 0.0
            val lastLevelOfIndent = HashMap<Double, Int>()
            val lastParentOfLevel = HashMap<Int, TocEntry>()
            for (a in doc.select("a[filepos]")) {
                val pos = a.attr("filepos").toLongOrNull() ?: continue
                if (pos >= bytes.size) continue
                val ind = indent(a)
                val href = target(pos.toInt())
                val item = TocEntry(report.row(a.text().trim(), href), href)
                val level = minOf(
                    if (ind > lastIndent) lastLevel + 1 else if (ind == lastIndent) lastLevel else lastLevelOfIndent[ind] ?: maxOf(0, lastLevel - 1),
                    MobiLimits.MAX_NESTING,
                )
                if (level > lastLevel) {
                    val li = lastItem
                    if (li != null) { li.children += item; lastParentOfLevel[level] = li } else toc += item
                } else {
                    val parent = lastParentOfLevel[level]
                    if (parent != null) parent.children += item else toc += item
                }
                lastItem = item; lastLevel = level; lastIndent = ind; lastLevelOfIndent[ind] = level
            }
        }
        val cleaned = cleanDocument(doc, meta.title, report, rewrite)
        sections += Section(fileName(i), cleaned.xhtml, true, cleaned.svg)
        titles += firstHeading(cleaned.xhtml, report)
    }
    if (toc.isEmpty()) {
        fun map(n: Part.NcxItem, depth: Int): TocEntry {
            if (depth > MobiLimits.MAX_NESTING) corrupt("Contents nested too deep")
            val href = target((n.offset ?: 0).coerceIn(0, bytes.size - 1))
            return TocEntry(report.row(n.label, href), href).also { e -> n.children.forEach { e.children += map(it, depth + 1) } }
        }
        toc += ncxEntries(part) { map(it, 0) }
    }
    if (toc.isEmpty()) {
        report.fallbackToc = true
        for (i in sections.indices) titles[i]?.let { toc += TocEntry(report.row(it, sections[i].file), sections[i].file) }
        if (toc.isEmpty()) toc += TocEntry(meta.title, sections[0].file)
    }
    return finish(Book(meta, sections, res.list, toc, res.cover()), report)
}

private fun Int.base32() = toString(32).uppercase()

internal fun readKf8(part: Part, input: ByteArray, report: Report): Book {
    val h = part.header
    val raw = part.allText()
    val fdst: List<Pair<Int, Int>> = try {
        val r = part.record(h.fdst.toInt())
        if (r.ascii(0, 4) != "FDST") corrupt("Missing FDST record")
        val count = r.u32(8)
        if (12 + count * 8 > r.size) corrupt("FDST longer than its record")
        // Real books hold a few flows; each is a boxed pair here, and each could be a file.
        if (count > MobiLimits.MAX_EPUB_FILES) tooLarge("FDST of $count flows, over the limit of ${MobiLimits.MAX_EPUB_FILES} files")
        List(count.toInt()) { i -> r.u32(12 + i * 8).toInt() to r.u32(16 + i * 8).toInt() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: MobiError) {
        if (e.failure == MobiFailure.TooLarge) throw e
        emptyList()
    } catch (_: Exception) {
        emptyList()
    }
    class Frag(val insertOffset: Int, val index: Int, val offset: Int, val length: Int)
    class Skel(val numFrag: Int, val offset: Int, val length: Int)

    val skels = part.index(h.skel.toInt()).table.map { e -> Skel(e.tags.getValue(1)[0], e.tags.getValue(6)[0], e.tags.getValue(6)[1]) }
    val frags = part.index(h.frag.toInt()).table.map { e ->
        Frag(e.name.toInt(), e.tags.getValue(4)[0], e.tags.getValue(6)[0], e.tags.getValue(6)[1])
    }
    val res = Resources(part, report)
    val meta = meta(part, input, report)

    class Sec(val skel: Skel, val frags: List<Frag>)
    var cursor = 0
    val secs = skels.map { s -> Sec(s, frags.subList(cursor, cursor + s.numFrag)).also { cursor += s.numFrag } }
    val fragSection = HashMap<Int, Int>()
    secs.forEachIndexed { i, s -> s.frags.forEach { if (it.index !in fragSection) fragSection[it.index] = i } }
    val fragById = frags.associateBy { it.index }

    val attrRegex = Regex("\\s(id|name|aid)\\s*=\\s*['\"]([^'\"]*)['\"]", RegexOption.IGNORE_CASE)
    fun posTarget(fid: Int, off: Int): String? {
        val index = fragSection[fid] ?: return null
        val s = secs[index]
        val f = fragById.getValue(fid)
        if (off == 0 && s.frags.firstOrNull()?.index == fid) return fileName(index)
        val start = s.skel.offset + s.skel.length + f.offset + off
        val end = minOf(start + 4096, s.skel.offset + s.skel.length + f.offset + f.length, raw.size)
        if (start >= end) return fileName(index)
        report.budget.work((end - start).toLong())
        val str = part.decode(raw.copyOfRange(start, end))
        val m = attrRegex.find(str) ?: return fileName(index)
        // Upstream takes the first of the three; the id of the same tag is the one that will survive.
        val tagStart = str.lastIndexOf('<', m.range.first).coerceAtLeast(0)
        val tagEnd = str.indexOf('>', m.range.first).let { if (it < 0) str.length else it }
        val inTag = attrRegex.findAll(str.substring(tagStart, tagEnd)).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
        val anchor = inTag["id"] ?: inTag["name"] ?: inTag["aid"]?.let { "aid-$it" } ?: return fileName(index)
        return fileName(index) + "#" + fixId(anchor)
    }

    val flows = HashMap<Int, String?>()
    lateinit var replace: (String, String) -> String

    val flowsOpen = HashSet<Int>() // a flow naming itself, directly or not, must not recurse forever
    var flowDepth = 0
    var flowBytes = 0L
    fun budget(bytes: Int) {
        flowBytes += bytes
        if (flowBytes > MobiLimits.MAX_TEXT_BYTES) tooLarge("Text used over and over")
    }

    fun flow(id: Int, mime: String?): String? = flows.getOrPut(id) {
        if (!flowsOpen.add(id)) return null
        val (from, to) = fdst.getOrNull(id) ?: return@getOrPut null
        if (flowDepth >= MobiLimits.MAX_NESTING) corrupt("Flows nested too deep")
        budget(to - from)
        val text = part.decode(raw.slice2(from, to))
        val isCss = mime == "text/css" || mime == null
        val path = "res/flow" + id.toString().padStart(4, '0') + if (isCss) ".css" else ".svg"
        // A flow sits next to the images it names.
        flowDepth++
        val body = replace(text, "").let { if (isCss) dropFontFacesWithoutFile(it) else it }
        flowDepth--
        report.budget.output(3L * body.length) // the most a character can take in UTF-8
        val encoded = body.encodeToByteArray()
        res.list += Resource(path, if (isCss) "text/css" else "image/svg+xml", Slice(encoded, 0, encoded.size))
        path
    }

    // Scans for `kindle:` by hand: this runs over whole chapters and Regex on wasm is the slow part.
    replace = { s, prefix ->
        val out = StringBuilder(s.length)
        var i = 0
        while (true) {
            val k = s.indexOf("kindle:", i)
            if (k < 0) { out.append(s, i, s.length); break }
            out.append(s, i, k)
            var e = k
            while (e < s.length && s[e] !in "\"')> \t\r\n") e++
            val uri = s.substring(k, e)
            i = e
            val mime = uri.substringAfter("?mime=", "").ifEmpty { null }
            val bare = uri.substringBefore('?')
            val parts = bare.split(':')
            val replaced = when {
                bare.startsWith("kindle:embed:") -> {
                    val id = parts[2].toIntOrNull(32)
                    report.imagesReferenced++
                    val path = id?.let { res.image(it - 1) }
                    if (path == null) report.imagesMissing++
                    path?.removePrefix("res/")?.let { prefix + it } ?: ""
                }
                bare.startsWith("kindle:flow:") -> {
                    parts[2].toIntOrNull(32)?.let { flow(it, mime) }?.removePrefix("res/")?.let { prefix + it } ?: ""
                }
                bare.startsWith("kindle:pos:fid:") && parts.size >= 6 -> {
                    val fid = parts[3].toIntOrNull(32)
                    val off = parts[5].toIntOrNull(32)
                    if (fid != null && off != null) posTarget(fid, off) ?: "" else ""
                }
                else -> uri
            }
            // A short link can become a long anchor, in the text before anything else counts it.
            report.budget.output(2L * replaced.length)
            checkSectionSize(out.length.toLong() + replaced.length)
            out.append(replaced)
        }
        out.toString()
    }

    val sections = ArrayList<Section>()
    var copied = 0L
    secs.forEachIndexed { i, s ->
        report.budget.check()
        val length = s.skel.length + s.frags.sumOf { it.length }
        checkSectionSize(length.toLong())
        budget(length)
        val sectionRaw = raw.slice2(s.skel.offset, s.skel.offset + length)
        var skeleton = sectionRaw.copyOfRange(0, s.skel.length)
        for (f in s.frags) {
            val at = f.insertOffset - s.skel.offset
            if (at < 0 || at > skeleton.size) corrupt("Bad fragment offset")
            val o = s.skel.length + f.offset
            skeleton = skeleton.copyOfRange(0, at) + sectionRaw.slice2(o, o + f.length) + skeleton.copyOfRange(at, skeleton.size)
            if (skeleton.size > raw.size) corrupt("Fragments larger than the text")
            copied += skeleton.size
            if (copied > MobiLimits.MAX_ASSEMBLY_COPY_BYTES) tooLarge("Too many fragments")
        }
        val html = part.decode(skeleton)
        report.sourceChars += visibleChars(html)
        val cleaned = cleanDocument(parseSection(replace(html, "res/"), report), meta.title, report) {}
        sections += Section(fileName(i), cleaned.xhtml, s.frags.isNotEmpty(), cleaned.svg)
    }

    fun map(n: Part.NcxItem, depth: Int): TocEntry {
        if (depth > MobiLimits.MAX_NESTING) corrupt("Contents nested too deep")
        val href = n.pos?.takeIf { it.size >= 2 }?.let { posTarget(it[0], it[1]) } ?: sections[0].file
        return TocEntry(parseHtml(report.row(n.label, href), report).text(), href).also { e -> n.children.forEach { e.children += map(it, depth + 1) } }
    }
    val toc = ArrayList<TocEntry>()
    toc += ncxEntries(part) { map(it, 0) }
    if (toc.isEmpty()) {
        report.fallbackToc = true
        toc += TocEntry(meta.title, sections[0].file)
    }
    return finish(Book(meta, sections, res.list, toc, res.cover()), report)
}

/** The book's own contents; a broken index only loses the contents, and the caller falls back. */
private fun ncxEntries(part: Part, map: (Part.NcxItem) -> TocEntry): List<TocEntry> = try {
    part.ncx().orEmpty().map(map)
} catch (e: MobiError) {
    if (e.failure == MobiFailure.TooLarge) throw e
    emptyList()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    emptyList()
}

/** Drops dead fragments, so a link goes at worst to the top of the right chapter. */
private fun finish(book: Book, report: Report): Book {
    val idRegex = Regex(" id=\"([^\"]*)\"")
    val ids = book.sections.associate { it.file to idRegex.findAll(it.xhtml).map { m -> m.groupValues[1] }.toHashSet() }
    fun alive(href: String): Boolean {
        val file = href.substringBefore('#')
        val set = ids[file] ?: return false
        return '#' !in href || href.substringAfter('#') in set
    }
    val hrefRegex = Regex(" href=\"(s\\d{4,}\\.xhtml[^\"]*)\"")
    for (s in book.sections) {
        s.xhtml = hrefRegex.replace(s.xhtml) { m ->
            report.links++
            val href = m.groupValues[1]
            if (alive(href)) m.value else { report.deadLinks++; " href=\"${href.substringBefore('#')}\"" }
        }
    }
    fun fix(e: TocEntry) {
        if (!alive(e.href)) { report.deadLinks++; e.href = e.href.substringBefore('#') }
        e.children.forEach(::fix)
    }
    book.toc.forEach(::fix)
    return book
}
