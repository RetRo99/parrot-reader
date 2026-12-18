package com.retro99.epub.api

/**
 * Whether an EPUB carries its own narration (media overlays), the one rule for Android, iPhone and
 * the web. At import it makes the book READALOUD, which is stored and synced, so every device must
 * answer the same. Narrated when the metadata gives a duration over 0 (some EPUBs say 0.0 with no
 * audio), or any resource is audio (any `audio/` type) or SMIL (by type or a `.smil` href).
 */
fun isNarratedEpub(durationSeconds: Double?, resourceMediaTypes: List<String>, resourceHrefs: List<String>): Boolean =
    (durationSeconds != null && durationSeconds > 0.0) ||
        resourceMediaTypes.any { type -> type.lowercase().let { it.startsWith("audio/") || "smil" in it } } ||
        resourceHrefs.any { href -> href.endsWith(".smil") }
