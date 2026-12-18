package com.retro99.reader.ui.media.smil

import com.retro99.epub.api.SmilClip
import com.retro99.reader.ui.di.ReaderScope
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

/**
 * Represents a cached set of clips for a single chapter.
 *
 * @property clips The parsed clips for this chapter
 * @property isParsed Whether parsing has completed (to avoid duplicate work)
 */
data class ChapterClipData(
    val clips: List<SmilClip>,
    val isParsed: Boolean = true,
)

/**
 * Thread-safe, no-eviction cache for parsed SMIL clips.
 *
 * Stores clips by normalized chapter href. Once a chapter's clips are parsed,
 * they remain in memory for the session to avoid re-parsing.
 *
 * This cache is designed to be shared across the reader session and should
 * be cleared when the reader is closed.
 */
@Scope(ReaderScope::class)
@Scoped
class SmilClipCache {

    private val lock = SynchronizedObject()
    private val cache = mutableMapOf<String, ChapterClipData>()

    /**
     * Checks if a chapter's clips have already been parsed.
     *
     * @param chapterHref Normalized chapter href (without fragment)
     * @return true if clips are cached and parsing is complete
     */
    fun isParsed(chapterHref: String): Boolean = synchronized(lock) {
        cache[chapterHref]?.isParsed == true
    }

    /**
     * Gets cached clips for a chapter, if available.
     *
     * @param chapterHref Normalized chapter href (without fragment)
     * @return Cached clips, or null if not yet parsed
     */
    fun getClips(chapterHref: String): List<SmilClip>? = synchronized(lock) {
        cache[chapterHref]?.takeIf { it.isParsed }?.clips
    }

    internal fun putClips(chapterHref: String, claim: ChapterClipData, clips: List<SmilClip>): Boolean = synchronized(lock) {
        if (cache[chapterHref] !== claim) return@synchronized false
        cache[chapterHref] = ChapterClipData(clips = clips)
        true
    }

    /** The pending entry identifies the parser that may publish or release this chapter. */
    internal fun tryClaimParsing(chapterHref: String): ChapterClipData? = synchronized(lock) {
        if (cache.containsKey(chapterHref)) return@synchronized null
        ChapterClipData(clips = emptyList(), isParsed = false).also { cache[chapterHref] = it }
    }

    internal fun abandonParsing(chapterHref: String, claim: ChapterClipData) {
        synchronized(lock) {
            if (cache[chapterHref] === claim) cache.remove(chapterHref)
        }
    }

    /**
     * Gets all cached clips across all chapters.
     * Useful for operations that need access to all parsed clips.
     *
     * @return All cached clips, sorted by chapter
     */
    fun getAllClips(): List<SmilClip> = synchronized(lock) {
        cache.values
            .filter { it.isParsed }
            .flatMap { it.clips }
    }

    /**
     * Gets the set of chapter hrefs that have been parsed.
     *
     * @return Set of normalized chapter hrefs
     */
    fun getParsedChapters(): Set<String> = synchronized(lock) {
        cache.filterValues { it.isParsed }.keys.toSet()
    }

    /**
     * Clears all cached data.
     * Should be called when the reader session ends.
     */
    fun clear() = synchronized(lock) {
        cache.clear()
    }

    /**
     * Gets cache statistics for diagnostics.
     *
     * @return Pair of (parsed chapter count, total clip count)
     */
    fun getStats(): Pair<Int, Int> = synchronized(lock) {
        val parsedCount = cache.count { it.value.isParsed }
        val clipCount = cache.values.filter { it.isParsed }.sumOf { it.clips.size }
        Pair(parsedCount, clipCount)
    }
}

