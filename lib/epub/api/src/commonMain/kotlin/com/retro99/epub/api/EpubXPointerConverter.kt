package com.retro99.epub.api

import com.retro99.base.result.AppResult

/**
 * Converts between KOReader's EPUB position (a CREngine XPointer) and a place in a Parrot copy of
 * the same book: a chapter file, a share of its text and a text quote. Reads the book's spine and
 * the one chapter it needs; no network.
 */
interface EpubXPointerConverter {
    /**
     * KOReader [progress] (the kosync `progress` string) in the EPUB at [filePath]. [percentage] is
     * KOReader's own layout share (0..1), used only when the pointer cannot be used at all.
     * [EpubPointerToParrot.place] is null only when the rung is [XPointerRung.None].
     */
    suspend fun toParrot(filePath: String, progress: String?, percentage: Double?): AppResult<EpubPointerToParrot>

    /**
     * The XPointer for a Parrot place: [href] is the chapter's path in the EPUB as locators name it,
     * [progression] its share of the chapter text, [quote] the text at the place. Null when [href]
     * is not in the book's spine.
     */
    suspend fun fromParrot(filePath: String, href: String, progression: Double?, quote: TextQuote?): AppResult<ParrotToXPointer?>
}

/** Text around a place in Readium's shape: [highlight] starts at the place. */
data class TextQuote(val before: String, val highlight: String, val after: String)

/**
 * A place in an EPUB copy. [progression] is the share of the chapter's text before it (Unicode
 * code points of the text as KOReader counts it), 0..1, not Readium's layout-based progression.
 */
data class EpubPlace(val href: String, val progression: Double, val quote: TextQuote?)

/** How far the pointer could be followed. */
enum class XPointerRung {
    /** Fragment, element path, text node and offset all resolved. */
    Full,

    /** The text node resolved, the offset did not: its start. */
    OffsetDropped,

    /** The text node or a later element step did not resolve: the start of the deepest element that did. */
    ElementStart,

    /** The fragment resolved to a spine item and nothing under it did, or it is not XHTML: its start. */
    ChapterStart,

    /** The pointer could not be used: KOReader's percentage as a share of the book's text. */
    Percentage,

    /** Nothing usable. */
    None,
}

data class EpubPointerToParrot(val place: EpubPlace?, val rung: XPointerRung)

/** How the place was found in the chapter. */
enum class ParrotToXPointerRung { Quote, Progression, ChapterStart }

data class ParrotToXPointer(val xpointer: KoXPointer, val rung: ParrotToXPointerRung)
