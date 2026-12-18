package com.retro99.server.implementation.source

import com.retro99.server.api.PositionOrigin
import com.retro99.server.api.ServerPosition

/** How a saved reading place moved this device forward (docs/prepare-smart-plan.md). */
enum class ReadingAdvance { Forward, EnteredChapter }

/**
 * Only this device's own reading counts: forward in the same file, or into the next file.
 * Opening on the saved page, any move back, and jumps of two or more files count for nothing.
 */
fun readingAdvance(stored: ServerPosition?, incoming: ServerPosition): ReadingAdvance? {
    if (incoming.origin != PositionOrigin.User || stored == null) return null
    val from = stored.locatorHref?.normalizedHref() ?: return null
    val to = incoming.locatorHref?.normalizedHref() ?: return null
    val before = stored.totalProgression
    val after = incoming.totalProgression
    if (from == to) {
        return if (before != null && after != null && after > before) ReadingAdvance.Forward else null
    }
    val fromIndex = stored.chapterIndex
    val toIndex = incoming.chapterIndex
    val isNextFile = if (fromIndex != null && toIndex != null) {
        toIndex == fromIndex + 1
    } else {
        before != null && after != null && after > before && after - before <= NEXT_FILE_MAX_STEP
    }
    return if (isNextFile) ReadingAdvance.EnteredChapter else null
}

internal fun String.normalizedHref(): String = substringBefore('#').trimStart('/')

private const val NEXT_FILE_MAX_STEP = 0.15
