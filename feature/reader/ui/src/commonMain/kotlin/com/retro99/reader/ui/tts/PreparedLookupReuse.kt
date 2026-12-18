package com.retro99.reader.ui.tts

/**
 * May a prepared-audio lookup begun earlier (when the chapter's sentences loaded) answer Play now? Same chapter, young enough,
 * and begun under the account state Play sees: a lookup begun while the profile had no cloud link (or under another profile)
 * says "nothing prepared" and must not outlive a sign-in or a profile change.
 */
internal fun mayReusePreparedLookup(sameChapter: Boolean, ageMs: Long, maxAgeMs: Long, startedUnder: String, now: String): Boolean =
    sameChapter && ageMs < maxAgeMs && startedUnder == now
