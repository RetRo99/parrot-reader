package com.retro99.reader.ui.reader

import com.retro99.base.text.indexOfChapterHref
import com.retro99.epub.api.EpubPageList
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The book pages a screen shows: "Page [first] of [total]", or "Pages [first]–[last] of [total]". */
data class BookPageInfo(
    val first: String,
    val last: String = first,
    val total: String? = null,
    /** Shown whatever the setting says: a fixed-layout book, whose chapters are single pages. */
    val always: Boolean = false,
)

/**
 * Page numbers for the whole book. A book with a print page list ([EpubPageList.pages]) shows
 * its printed pages; any other shows its position and the number of positions, which Readium
 * counts from the file (1024 bytes each, one per page of a fixed-layout book), so a font size
 * or window size does not change them.
 */
internal class BookPages(private val pageList: EpubPageList?, private val positionCount: Int?) {

    private val pages = pageList?.pages.orEmpty()
    private val readingOrder = pageList?.readingOrder.orEmpty()
    private val pageChapters = pages.map { page -> indexOf(page.href) }
    private val total = pages.lastOrNull()?.label?.takeIf { it.toIntOrNull() != null }

    val hasPrintPages: Boolean get() = pages.isNotEmpty()
    val fixedLayout: Boolean get() = pageList?.fixedLayout == true

    /** The pages starting in [href]: their element ids in order, "" for one starting with the file. */
    fun ids(href: String): List<String> = indicesIn(href).map { pages[it].fragment.orEmpty() }

    /**
     * The print pages on screen in [href], from [PrintPageScript]'s answer: [before] the last of
     * [ids] that starts at or before the screen's start, [onScreen] the last that starts before
     * its end (-1 for none). Null before the book's first print page. [atFileStart]: the screen
     * shows the start of [href], where a page marker usually follows the chapter's heading.
     */
    fun printPage(href: String, before: Int, onScreen: Int, atFileStart: Boolean = false): BookPageInfo? {
        val here = indicesIn(href)
        val chapter = indexOf(href)
        val start = here.getOrNull(before)
            ?: here.getOrNull(0)?.takeIf { atFileStart && onScreen >= 0 }
            ?: pageChapters.indexOfLast { it in 0 until chapter }
                .takeIf { it >= 0 }
            ?: here.getOrNull(0)?.takeIf { onScreen >= 0 } // the book's first page, below a heading
        if (start == null) return null
        val end = here.getOrNull(onScreen)?.coerceAtLeast(start) ?: start
        return BookPageInfo(pages[start].label, pages[end].label, total)
    }

    /** "Page [position] of [positionCount]", when both are known. */
    fun computedPage(position: Int?): BookPageInfo? {
        val count = positionCount?.takeIf { it > 0 } ?: return null
        val current = position?.coerceIn(1, count) ?: return null
        return BookPageInfo(current.toString(), total = count.toString())
    }

    private fun indicesIn(href: String): List<Int> {
        val chapter = indexOf(href)
        if (chapter < 0) return emptyList()
        return pages.indices.filter { index -> pageChapters[index] == chapter }
    }

    private fun indexOf(href: String): Int = readingOrder.indexOfChapterHref(href)
}

/** Finds which of a chapter's print pages are on screen; its answer is "before,onScreen". */
internal object PrintPageScript {

    fun script(ids: List<String>): String = """
        (function(ids) {
            var vw = window.innerWidth, vh = window.innerHeight, before = -1, onScreen = -1;
            for (var i = 0; i < ids.length; i++) {
                if (ids[i] === "") { before = i; onScreen = i; continue; }
                var element = document.getElementById(ids[i]);
                if (!element || element.getClientRects().length === 0) continue;
                var rect = element.getBoundingClientRect();
                if (rect.left >= vw || rect.top >= vh) continue;
                onScreen = i;
                // Before the screen, or at the top of its first column: the screen starts on it.
                if (rect.left < 0 || rect.top < 0 || (rect.top < vh * 0.1 && rect.left < vw / 2)) before = i;
            }
            return before + "," + onScreen;
        })(${Json.encodeToString(ids)})
    """.trimIndent()

    /** The script's answer as (before, onScreen); WebView answers in JSON, so quotes are dropped. */
    fun parse(raw: String?): Pair<Int, Int>? {
        val parts = raw?.trim()?.trim('"')?.split(',') ?: return null
        val before = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val onScreen = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return before to onScreen
    }
}
