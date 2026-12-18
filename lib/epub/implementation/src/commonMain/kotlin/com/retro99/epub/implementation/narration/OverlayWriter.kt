package com.retro99.epub.implementation.narration

/** One narrated text unit: [unitId] is read from [beginMs] to [endMs] of the audio file at [audioHref]. */
class OverlayClip(val unitId: String, val audioHref: String, val beginMs: Long, val endMs: Long)

/**
 * A SMIL 3 overlay for one chapter. [textHref] is the chapter's path and every [OverlayClip.audioHref]
 * is a path, both relative to the SMIL file's folder and already URL-encoded.
 */
fun smilFor(textHref: String, clips: List<OverlayClip>): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    append("<smil xmlns=\"http://www.w3.org/ns/SMIL\" xmlns:epub=\"http://www.idpf.org/2007/ops\" version=\"3.0\">\n")
    append("  <body><seq epub:textref=\"$textHref\">\n")
    clips.forEachIndexed { i, clip ->
        append("    <par id=\"par${i + 1}\"><text src=\"$textHref#${clip.unitId}\"/>")
        append("<audio src=\"${clip.audioHref}\" clipBegin=\"${seconds(clip.beginMs)}\" clipEnd=\"${seconds(clip.endMs)}\"/></par>\n")
    }
    append("  </seq></body>\n</smil>\n")
}

private fun seconds(ms: Long): String = "${ms / 1000}.${(ms % 1000).toString().padStart(3, '0')}s"

/** `H:MM:SS.mmm`, the form of `media:duration`. */
fun mediaDuration(ms: Long): String {
    val total = ms / 1000
    return "${total / 3600}:${(total / 60 % 60).toString().padStart(2, '0')}:" +
        "${(total % 60).toString().padStart(2, '0')}.${(ms % 1000).toString().padStart(3, '0')}"
}

/** A SMIL file to list in the manifest: [href] is relative to the package document and URL-encoded. */
class SmilItem(val id: String, val href: String, val durationMs: Long)

class AudioItem(val id: String, val href: String, val mediaType: String)

/**
 * Edits the package document text and keeps everything else as it was: [overlays] (chapter manifest
 * id to SMIL id) become `media-overlay` attributes, [smils] and [audio] become manifest items, and
 * the metadata gets the book's and each SMIL's `media:duration` and the active class. A non-null [title]
 * becomes the book's title (the narrated edition is named apart from the ebook it was made from).
 */
fun rewritePackage(
    opf: String,
    overlays: Map<String, String>,
    smils: List<SmilItem>,
    audio: List<AudioItem>,
    totalDurationMs: Long,
    title: String? = null,
): String {
    val itemTag = Regex("""<item\b[^>]*>""")
    var result = itemTag.replace(opf) { match ->
        val tag = match.value
        val id = Regex("""\bid\s*=\s*["']([^"']*)["']""").find(tag)?.groupValues?.get(1)
        val smilId = overlays[id] ?: return@replace tag
        val cleaned = tag.replace(Regex("""\s+media-overlay\s*=\s*("[^"]*"|'[^']*')"""), "")
        val close = if (cleaned.endsWith("/>")) "/>" else ">"
        cleaned.removeSuffix(close).trimEnd() + " media-overlay=\"$smilId\"" + close
    }
    val items = buildString {
        smils.forEach { append("    <item id=\"${it.id}\" href=\"${it.href}\" media-type=\"application/smil+xml\"/>\n") }
        audio.forEach { append("    <item id=\"${it.id}\" href=\"${it.href}\" media-type=\"${it.mediaType}\"/>\n") }
    }
    result = insertBefore(result, "</manifest>", items)
    val metas = buildString {
        append("    <meta property=\"media:duration\">${mediaDuration(totalDurationMs)}</meta>\n")
        smils.forEach { append("    <meta property=\"media:duration\" refines=\"#${it.id}\">${mediaDuration(it.durationMs)}</meta>\n") }
        append("    <meta property=\"media:active-class\">-epub-media-overlay-active</meta>\n")
    }
    result = insertBefore(result, "</metadata>", metas)
    return if (title == null) result else withTitle(result, title)
}

/** The text of the first `<dc:title>` replaced by [title] (a package without one gets it); the tag's attributes stay. */
private fun withTitle(opf: String, title: String): String {
    val escaped = title.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val tag = Regex("""(<dc:title\b[^>]*>)[^<]*(</dc:title>)""")
    val found = tag.find(opf) ?: return insertBefore(opf, "</metadata>", "    <dc:title>$escaped</dc:title>\n")
    return opf.replaceRange(found.range, found.groupValues[1] + escaped + found.groupValues[2])
}

private fun insertBefore(text: String, marker: String, insertion: String): String {
    val at = text.lastIndexOf(marker)
    require(at >= 0) { "package document has no $marker" }
    return text.substring(0, at) + insertion + text.substring(at)
}
