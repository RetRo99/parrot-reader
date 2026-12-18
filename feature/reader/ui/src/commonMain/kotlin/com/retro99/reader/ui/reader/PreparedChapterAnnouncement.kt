package com.retro99.reader.ui.reader

/** What a screen reader should say about preparing, when it should say anything at all. */
internal sealed interface PreparedChapterAnnouncement {

    /** "Preparing, <pct>". [percent] is one of 0, 25, 50 and 75. */
    data class Progress(val percent: Int) : PreparedChapterAnnouncement

    /** "Chapter ready", once. */
    data object Ready : PreparedChapterAnnouncement
}

/**
 * The design's accessibility rule: progress at 25 % steps, and "Chapter ready" on finish.
 *
 * The step, not the exact percentage, is what is returned: the row's live region only
 * speaks when its text changes, so quantising here is what turns three hundred sentences
 * into four announcements. Everything else says nothing, because every other state is a
 * settled one the reader will read when it is reached.
 */
internal fun preparedChapterAnnouncement(state: PreparedChapterRowState): PreparedChapterAnnouncement? =
    when (state) {
        is PreparedChapterRowState.Preparing -> PreparedChapterAnnouncement.Progress(
            percent = if (state.total > 0) {
                state.done * 100 / state.total / ANNOUNCE_STEP * ANNOUNCE_STEP
            } else {
                0
            },
        )
        is PreparedChapterRowState.Ready -> PreparedChapterAnnouncement.Ready
        else -> null
    }

private const val ANNOUNCE_STEP = 25
