package com.retro99.epub.api

/** A narration clip's place in its audio file, in seconds: it plays over [clipBegin, clipEnd). */
interface NarrationClip {
    val clipBegin: Double
    val clipEnd: Double
}

/**
 * Narration (media overlay) timing, one copy for Android's playback service and iPhone's
 * MediaOverlayPlayer.swift. The web's narration loop runs in JS (narration-glue.mjs, a tick
 * every 100 ms on the page's audio element), so narration-clock.mjs keeps its own copy, pinned
 * to these rules by web/tools/narration-clock-check.mjs.
 */
object NarrationClock {
    /** How far past the last clip's end a file's narration counts as ended. */
    const val END_SLACK_SECONDS = 0.2

    /** The clip playing at [seconds] among one audio file's clips in time order; null between clips. */
    fun <C : NarrationClip> clipAt(fileClips: List<C>, seconds: Double): C? = indexAt(fileClips, seconds).takeIf { it >= 0 }?.let(fileClips::get)

    /** [clipAt]'s index, -1 between clips. */
    fun indexAt(fileClips: List<NarrationClip>, seconds: Double): Int {
        var low = 0
        var high = fileClips.size - 1
        while (low <= high) {
            val mid = (low + high) / 2
            val clip = fileClips[mid]
            when {
                seconds < clip.clipBegin -> high = mid - 1
                seconds >= clip.clipEnd -> low = mid + 1
                else -> return mid
            }
        }
        return -1
    }

    /**
     * Whether narration of this audio file is over at [seconds]: past its last clip, even when
     * the file goes on (chapters that share one file).
     */
    fun ended(fileClips: List<NarrationClip>, seconds: Double): Boolean {
        val last = fileClips.lastOrNull() ?: return false
        return seconds > last.clipEnd + END_SLACK_SECONDS
    }

    /** The index of the clip a page at [progression] of the chapter starts at; null for no progression. */
    fun clipIndexForProgression(progression: Double?, clipCount: Int): Int? {
        if (progression == null || progression <= 0.0 || clipCount <= 0) return null
        return (progression * clipCount).toInt().coerceIn(0, clipCount - 1)
    }

    /**
     * Like [clipIndexForProgression] but counting sentences, not clips: a sentence across two audio files has two clips with
     * the same [clipSentences] key (QA-BUG-0481). Returns the first clip of the sentence the share falls in.
     */
    fun clipIndexForProgression(progression: Double?, clipSentences: List<String?>): Int? {
        val starts = clipSentences.indices.filter { it == 0 || clipSentences[it] == null || clipSentences[it] != clipSentences[it - 1] }
        return clipIndexForProgression(progression, starts.size)?.let(starts::get)
    }

    /**
     * A clip's sentence key for [clipIndexForProgression], the one rule every path uses (QA-BUG-0481): its text source when that
     * names a fragment, else null (its own sentence). A bare or empty fragment names none.
     */
    fun sentenceKey(textSrc: String): String? = sentenceKey(textSrc.substringBefore('#'), textSrc.substringAfter('#', ""))

    /** [sentenceKey] for a clip whose chapter path and fragment are kept apart; a null or empty [fragmentId] names no fragment. */
    fun sentenceKey(textHref: String, fragmentId: String?): String? =
        fragmentId?.takeIf { it.isNotEmpty() }?.let { "$textHref#$it" }
}
