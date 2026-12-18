package com.retro99.reader.ui.navigator

/**
 * Whether the headless extractor's answer for a chapter can be trusted to be the reader's
 * answer too.
 *
 * The parity gate (`docs/prepare-queue-plan.md` section 6) compared 36 chapters of five
 * public-domain books and found the two paths identical, character for character, on 33 of
 * them. The three that differed were all chapters where the **reader's** path produced no
 * sentence list at all, for two reasons visible in the chapter's own bytes:
 *
 *  1. a run of three or more full stops, on which the reader's extraction script did not
 *     terminate. **Fixed**: the script judges the run at its last stop, as this module's
 *     Kotlin splitter always did, and the gate's re-run matched that chapter. No longer a
 *     reason to refuse anything.
 *  2. a named entity reference that nothing declares, which makes the document not
 *     well-formed XML, which is how EPUB content documents are parsed. **Mostly fixed**:
 *     the Android reader is served the HTML names as numeric references
 *     ([numericHtmlEntities]), and the queue reads those same bytes. A name that is not
 *     HTML either is still refused: the reader cannot read such a chapter at all, so
 *     audio prepared for it could never be played.
 *
 * So the extractor is used only where the gate cleared it, rather than hoping the two agree.
 */
internal enum class HeadlessChapterTrust {
    TRUSTED,

    /** A named entity nothing declares: not well-formed XML, so the WebView will not parse it. */
    READER_CANNOT_PARSE,
}

internal fun headlessChapterTextIsTrustworthy(xhtml: String): Boolean =
    headlessChapterTrust(xhtml) == HeadlessChapterTrust.TRUSTED

/**
 * A parse error happens before any script runs, so it is the whole reason such a chapter
 * has no sentences.
 */
internal fun headlessChapterTrust(xhtml: String): HeadlessChapterTrust =
    if (hasUndeclaredNamedEntity(xhtml)) {
        HeadlessChapterTrust.READER_CANNOT_PARSE
    } else {
        HeadlessChapterTrust.TRUSTED
    }

/**
 * A `&name;` that is neither one of the five XML entities nor declared by the document's
 * own internal subset. Numeric references are always well-formed, and a bare `&` is not a
 * reference at all — books have plenty of those in their text.
 */
private fun hasUndeclaredNamedEntity(xhtml: String): Boolean {
    val declared = declaredEntities(xhtml)
    var index = 0
    while (index < xhtml.length) {
        val ampersand = xhtml.indexOf('&', index)
        if (ampersand < 0) return false
        val semicolon = xhtml.indexOf(';', ampersand + 1)
        index = ampersand + 1
        if (semicolon < 0 || semicolon - ampersand > MAX_ENTITY_NAME) continue
        val name = xhtml.substring(ampersand + 1, semicolon)
        if (name.isEmpty() || name.startsWith("#")) continue
        // Only a real name; "&a b;" is not a reference and neither is "&3 ;".
        if (!name.all { character -> character.isLetterOrDigit() || character == '.' || character == '-' }) continue
        if (name !in XML_ENTITIES && name !in declared) return true
    }
    return false
}

/** `<!DOCTYPE html [<!ENTITY nbsp "&#160;">]>` really does define it. */
internal fun declaredEntities(xhtml: String): Set<String> {
    val doctype = xhtml.indexOf("<!DOCTYPE", ignoreCase = true, startIndex = 0)
    if (doctype < 0) return emptySet()
    val open = xhtml.indexOf('[', doctype)
    val close = if (open < 0) -1 else xhtml.indexOf(']', open)
    if (open < 0 || close < 0) return emptySet()
    return Regex("""<!ENTITY\s+([^\s]+)""", RegexOption.IGNORE_CASE)
        .findAll(xhtml.substring(open, close))
        .mapTo(mutableSetOf()) { match -> match.groupValues[1] }
}

private const val MAX_ENTITY_NAME = 32

/** The only entity references XHTML predefines. */
internal val XML_ENTITIES = setOf("amp", "lt", "gt", "quot", "apos")
