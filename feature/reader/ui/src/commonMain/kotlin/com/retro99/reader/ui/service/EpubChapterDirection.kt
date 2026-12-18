package com.retro99.reader.ui.service

/**
 * The chapter's own text direction, "rtl" or "ltr", or null when it says none or must be left
 * alone. Readium Kotlin (ReadiumCss.injectDir) removes every dir attribute from html and body and
 * writes the one direction the whole book's layout has, so a Hebrew chapter in an English book
 * comes out left to right (QA-BUG-0174), and a left to right chapter in a Hebrew book right to left.
 * The dir attribute of html (then body) wins; without one the language of html (then body) when it is
 * a right to left one. A quoted element's own lang or dir is not the chapter's. A chapter in vertical
 * writing mode is left alone. shortcut: only the chapter's own markup and inline styles are read, not
 * a linked stylesheet; read those too if a book turns up that sets writing-mode there.
 */
internal fun chapterDirection(text: String): String? {
    val html = START_TAG.find(text.take(HEAD_SCAN)) ?: return null
    if (VERTICAL.containsMatchIn(text)) return null
    val body = BODY_TAG.find(text)?.value.orEmpty()
    (DIR.find(html.value) ?: DIR.find(body))?.let { return it.groupValues[1].lowercase() }
    val language = LANG.find(html.value)?.groupValues?.get(1) ?: LANG.find(body)?.groupValues?.get(1) ?: return null
    return if (language.lowercase().substringBefore('-') in RTL_LANGUAGES) "rtl" else null
}

/**
 * [text] with a style that gives the chapter's content its own direction. It is put on the
 * content rather than on html or body (Readium's pages are columns of the root, and a root direction
 * that differs from the book's would turn them) and only on what has no dir of its own, with no
 * specificity (:where), so an element's dir attribute or the book's own stylesheet still wins.
 */
fun withChapterDirection(text: String): String {
    val direction = chapterDirection(text) ?: return text
    val at = text.indexOf("</head>", ignoreCase = true)
    if (at < 0) return text
    return text.substring(0, at) + "<style id=\"parrot-chapter-direction\">:where(body > :not([dir])) { direction: $direction; }</style>" + text.substring(at)
}

private const val HEAD_SCAN = 4096
private val OPTIONS = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
private val START_TAG = Regex("<html\\b[^>]*>", OPTIONS)
private val BODY_TAG = Regex("<body\\b[^>]*>", OPTIONS)
// An attribute name, not the end of another one (data-dir, hreflang).
private val DIR = Regex("(?<![\\w:-])dir\\s*=\\s*[\"'](rtl|ltr)[\"']", RegexOption.IGNORE_CASE)
private val LANG = Regex("(?<![\\w-])(?:xml:)?lang\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val VERTICAL = Regex("writing-mode\\s*:\\s*(vertical|sideways)", RegexOption.IGNORE_CASE)
private val RTL_LANGUAGES = setOf("ar", "he", "iw", "fa", "ur", "yi", "ps", "sd", "ug", "dv", "ckb", "syr", "ku")
