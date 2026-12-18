package com.retro99.reader.ui.navigator

import java.net.URI

/**
 * The address to hand to the system for a link tapped in a book; null for anything else (http,
 * https, mailto and tel are opened). Characters a URI may not hold (a space, a quote, any non
 * ASCII letter) are percent-encoded first, as browsers do, so a link written loosely still opens;
 * what is already %XX stays as it is.
 */
internal fun externalLinkTarget(url: String): String? {
    val encoded = percentEncodeIllegal(url.trim())
    val scheme = runCatching { URI(encoded).scheme }.getOrNull()?.lowercase() ?: return null
    return encoded.takeIf { scheme == "http" || scheme == "https" || scheme == "mailto" || scheme == "tel" }
}

private const val LEGAL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#[]@!$&'()*+,;=%"

private fun percentEncodeIllegal(text: String): String = buildString {
    for (byte in text.toByteArray(Charsets.UTF_8)) {
        val char = (byte.toInt() and 0xFF).toChar()
        if (byte >= 0 && char in LEGAL) append(char)
        else append('%').append("0123456789ABCDEF"[(byte.toInt() shr 4) and 0xF]).append("0123456789ABCDEF"[byte.toInt() and 0xF])
    }
}

/**
 * Whether Readium may follow an internal link itself. Readium moves within the file it has
 * open fine; to another file it answers like a swipe and can land a screen off the link's target
 * (QA-BUG-0172), so Parrot goes there with [goAcrossResources].
 */
internal fun readiumFollowsLink(currentResource: String?, linkResource: String): Boolean =
    currentResource != null && currentResource == linkResource
