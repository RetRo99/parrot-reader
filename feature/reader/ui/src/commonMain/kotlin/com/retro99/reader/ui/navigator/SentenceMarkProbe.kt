package com.retro99.reader.ui.navigator

/** What the page shown says about its sentence marks: [UNKNOWN] is a page that did not answer, never "missing". */
enum class SentenceMarks { PRESENT, MISSING, UNKNOWN }

/** The cheapest question to a page: does it hold a sentence mark at all (one selector, no geometry). */
object SentenceMarkProbe {
    fun getScript(): String =
        "(function(){return document.querySelector('.parrot-sentence, [id*=\".xhtml-sentence\"]') ? 'present' : 'missing';})()"

    /** [raw] as the platform hands a script's string back: quoted, or null when nothing came back. */
    fun parse(raw: String?): SentenceMarks = when (raw?.trim()?.removeSurrounding("\"")) {
        "present" -> SentenceMarks.PRESENT
        "missing" -> SentenceMarks.MISSING
        else -> SentenceMarks.UNKNOWN
    }
}
