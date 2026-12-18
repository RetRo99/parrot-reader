package com.retro99.epub.implementation.xpointer

import com.retro99.epub.api.EpubPlace
import com.retro99.epub.api.EpubPointerToParrot
import com.retro99.epub.api.KoXPointer
import com.retro99.epub.api.ParrotToXPointer
import com.retro99.epub.api.ParrotToXPointerRung
import com.retro99.epub.api.TextQuote
import com.retro99.epub.api.XPointerRung
import com.retro99.epub.api.parseKoXPointer
import kotlin.math.floor

/**
 * The converter's logic without file access: [spine] is every spine resource of the book in order (what KOReader numbers as
 * DocFragments), [readChapter] gives a resource's XHTML or null.
 */
internal class XPointerEngine(
    private val spine: List<String>,
    private val readChapter: suspend (String) -> String?,
) {
    /** Chapters already built: one engine serves one book, and a caller asking about many places in it builds each chapter once. */
    private val doms = HashMap<String, ChapterDom?>()

    internal suspend fun domOf(href: String): ChapterDom? =
        if (href in doms) doms[href] else build(href).also { doms[href] = it }

    private val sheets = HashMap<String, String?>()

    /** A style sheet is read once for every chapter that links it. */
    private suspend fun sheet(path: String): String? = if (path in sheets) sheets[path] else readChapter(path).also { sheets[path] = it }

    private suspend fun build(href: String): ChapterDom? =
        if (isXhtml(href)) readChapter(href)?.let { buildChapterDom(it, chapterDisplayRules(it, href, ::sheet)) } else null

    suspend fun toParrot(progress: String?, percentage: Double?): EpubPointerToParrot {
        val pointer = progress?.let(::parseKoXPointer)
        val href = pointer?.let { spine.getOrNull((it.fragment ?: 1) - 1) }
        if (pointer != null && href != null) {
            val dom = domOf(href) ?: return atStart(href)
            val located = dom.locate(pointer)
            return EpubPointerToParrot(placeAt(href, dom, located.char), located.rung)
        }
        return byShare(percentage)
    }

    suspend fun fromParrot(href: String, progression: Double?, quote: TextQuote?): ParrotToXPointer? {
        val index = spine.indexOf(href)
        if (index < 0) return null
        val fragment = if (spine.size == 1) null else index + 1
        val start = ParrotToXPointer(KoXPointer(fragment), ParrotToXPointerRung.ChapterStart)
        val dom = domOf(href)?.takeIf { it.total > 0 } ?: return start
        val byQuote = quote?.let { dom.charOfQuote(it, progression) }
        if (byQuote != null) return ParrotToXPointer(dom.pointerAt(byQuote, fragment), ParrotToXPointerRung.Quote)
        if (progression == null || progression.isNaN()) return start
        val char = floor(progression * dom.total + ROUNDING).toInt().coerceIn(0, dom.total)
        return ParrotToXPointer(dom.pointerAt(char, fragment), ParrotToXPointerRung.Progression)
    }

    private fun atStart(href: String) = EpubPointerToParrot(EpubPlace(href, 0.0, null), XPointerRung.ChapterStart)

    private fun placeAt(href: String, dom: ChapterDom, char: Int) = EpubPlace(
        href = href,
        progression = if (dom.total == 0) 0.0 else (char.toDouble() / dom.total).coerceIn(0.0, 1.0),
        quote = dom.quoteAt(char),
    )

    /** KOReader's percentage as a share of the text of all the book's chapters (the pointer was no use). */
    private suspend fun byShare(percentage: Double?): EpubPointerToParrot {
        if (percentage == null || percentage.isNaN() || percentage < 0.0 || percentage > 1.0) return EpubPointerToParrot(null, XPointerRung.None)
        val lengths = spine.map { href -> build(href)?.total ?: 0 } // not kept: a whole book's DOMs at once would be heavy
        val all = lengths.sum()
        if (all == 0) return EpubPointerToParrot(null, XPointerRung.None)
        val target = percentage * all
        var before = 0
        for ((index, length) in lengths.withIndex()) {
            if (length > 0 && (target < before + length || index == lastTextIndex(lengths))) {
                val dom = domOf(spine[index])!!
                val char = floor(target - before + ROUNDING).toInt().coerceIn(0, dom.total)
                return EpubPointerToParrot(placeAt(spine[index], dom, char), XPointerRung.Percentage)
            }
            before += length
        }
        return EpubPointerToParrot(null, XPointerRung.None)
    }

    private fun lastTextIndex(lengths: List<Int>) = lengths.indexOfLast { it > 0 }

    private fun isXhtml(href: String): Boolean {
        val name = href.lowercase()
        return name.endsWith(".xhtml") || name.endsWith(".html") || name.endsWith(".htm") || name.endsWith(".xml")
    }

    private companion object {
        /** Keeps `share * total` from landing a hair under a whole character count. */
        const val ROUNDING = 1e-6
    }
}
