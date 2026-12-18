package com.retro99.books.data

import com.retro99.epub.api.isNarratedEpub
import org.readium.r2.shared.publication.Publication

/** Whether this publication has media overlays (audio narration): the one rule, lib/epub isNarratedEpub. */
fun Publication.hasMediaOverlays(): Boolean = isNarratedEpub(
    durationSeconds = metadata.duration,
    resourceMediaTypes = resources.map { it.mediaType?.toString().orEmpty() },
    resourceHrefs = resources.map { it.href.toString() },
)
