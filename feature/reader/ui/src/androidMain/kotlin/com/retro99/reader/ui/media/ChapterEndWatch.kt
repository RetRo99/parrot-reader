package com.retro99.reader.ui.media

import com.retro99.reader.ui.reader.NarrationChapterFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Android Auto's check that a chapter sharing its last file with the next one ends at the next one's start there
 * (QA-BUG-0259). Polled, so a seek past the end still counts. Round 5: it runs only for a chapter with such an end and only
 * while the player plays.
 */
internal class ChapterEndWatch(
    private val scope: CoroutineScope,
    private val pollMs: Long,
    /** The player's playlist track and position in it. */
    private val place: () -> Pair<Int, Long>,
    private val onEnd: () -> Unit,
) {
    private var frame: NarrationChapterFrame? = null
    private var playing = false
    private var job: Job? = null

    val watching: Boolean get() = job?.isActive == true

    fun chapter(frame: NarrationChapterFrame?) {
        this.frame = frame
        // A poll already running watches the old chapter's frame.
        job?.cancel()
        job = null
        update()
    }

    fun playing(isPlaying: Boolean) {
        playing = isPlaying
        update()
    }

    private fun update() {
        val watched = frame?.takeIf { it.hasOwnEnd && playing }
        if (watched == null) {
            job?.cancel()
            job = null
            return
        }
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                delay(pollMs)
                val (track, positionMs) = place()
                if (watched.ended(track, positionMs)) {
                    frame = null
                    onEnd()
                    return@launch
                }
            }
        }
    }
}
