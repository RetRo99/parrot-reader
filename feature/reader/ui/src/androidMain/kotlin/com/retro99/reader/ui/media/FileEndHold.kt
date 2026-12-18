package com.retro99.reader.ui.media

import com.retro99.reader.ui.reader.startPastFileEnd

/**
 * A start that may lie past its file's end, held until the file's length is known (round 4 item b): while it holds, the
 * reader sends no position update, since the service would find no sentence at that start and end the chapter.
 * Round 5: a seek by the person ends it (theirs wins over the repair), and so does a length that never comes (a wait
 * that runs out, or a player error), so position updates always come back.
 */
internal class FileEndHold {
    private class Check(val id: Int, val track: Int, val startMs: Long, val chapterStartInFileMs: Long)

    private var check: Check? = null
    private var updatesHeld = false

    /** The reader's own seeks not yet reported by the player, oldest first (round 7). */
    private val ownSeeks = ArrayDeque<OwnSeek>()

    private class OwnSeek(val track: Int, val targetMs: Long)
    private var lastId = 0

    /** Position updates are held (the start waits for its file's length). */
    val holding: Boolean get() = check != null && updatesHeld

    /** The repair of a start past its file's end still waits for the length (also after the hold's wait ran out). */
    val repairArmed: Boolean get() = check != null

    /** Holds [startMs] in playlist [track]; the id names this hold for its wait. */
    fun arm(track: Int, startMs: Long, chapterStartInFileMs: Long): Int {
        lastId++
        check = Check(lastId, track, startMs, chapterStartInFileMs)
        updatesHeld = true
        return lastId
    }

    /** A seek by the person: their place wins over the repair. */
    fun userSeek() {
        check = null
    }

    /**
     * The player moved by a seek it was asked for elsewhere (the notification, a headset, Android Auto, the service): to
     * [track] at [positionMs]. Anything but the held start is the person's seek.
     */
    fun seekSeen(track: Int, positionMs: Long, fileLengthMs: Long? = null) {
        // Each SEEK report answers the oldest seek not yet reported: the reader's own when it reports the target, or the
        // target clamped to the file's length. Every other report is someone else's (round 7).
        val own = ownSeeks.removeFirstOrNull()
        val held = check ?: return
        if (own != null && track == own.track && (positionMs == own.targetMs || positionMs == fileLengthMs)) return
        check = null
    }

    /** The reader is about to seek to the held start itself: the player reports that seek later, possibly clamped. */
    fun ownSeek(track: Int, targetMs: Long) {
        ownSeeks.addLast(OwnSeek(track, targetMs))
    }

    /** The reader closed: nothing waits for a length any more (QA-BUG-0252). */
    fun clear() {
        check = null
        ownSeeks.clear()
    }

    /**
     * The wait for hold [id] ran out with no length yet: position updates resume, but the repair stays armed, so a length
     * arriving later still moves a start past the file's end (round 6). True when the hold ended.
     */
    fun waitRanOut(id: Int): Boolean {
        val held = check ?: return false
        if (held.id != id || !updatesHeld) return false
        updatesHeld = false
        return true
    }

    /** The player failed: no length will come. True when a hold ended. */
    fun playerFailed(): Boolean {
        check ?: return false
        check = null
        return true
    }

    /**
     * The player is in [track] and knows its length [durationMs] (null: not yet). The hold ends once the length is known or
     * the player moved to another file; returns where to seek when the start was at or past the file's end.
     */
    fun lengthKnown(track: Int, durationMs: Long?): Pair<Int, Long>? {
        val held = check ?: return null
        if (track != held.track) {
            check = null
            return null
        }
        if (durationMs == null) return null
        check = null
        return startPastFileEnd(held.startMs, durationMs, held.chapterStartInFileMs)?.let { held.track to it }
    }
}
