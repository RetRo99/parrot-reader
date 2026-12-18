package com.retro99.reader.ui.audiobook

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookFinishMark
import com.retro99.reader.domain.model.PositionDomainModel

/** Where a queued book starts and whether its "finished" mark goes. */
data class QueuedStartPlan(
    /** The saved place to resume from; null starts the book over. */
    val resumeFrom: PositionDomainModel?,
    /** The book was finished and now starts again: it is no longer finished. */
    val clearFinishMark: Boolean,
)

/**
 * A finished book (its saved place at the end, or marked finished by hand) starts over when the
 * queue plays it, and its mark goes as "Mark as unread" would, so the shelf stops calling it
 * finished while it is being listened to again. Any other book resumes where it was.
 */
fun queuedStartPlan(saved: PositionDomainModel?, mark: BookFinishMark?): QueuedStartPlan {
    val markedFinished = mark?.finished == true
    val finished = markedFinished || BookFinish.reached(saved?.totalProgression, null)
    return QueuedStartPlan(resumeFrom = saved?.takeUnless { finished }, clearFinishMark = markedFinished)
}

/** A queued download on a connection that costs data waits for the person's yes. */
fun needsMobileDataAnswer(metered: Boolean, allowed: Boolean): Boolean = metered && !allowed

/**
 * Where the player opened by Listen / Continue listening starts. A finished book starts from its first
 * track, as the queue does and as after "Mark as unread" (QA-BUG-0390); any other resumes where it was.
 */
fun openStartPlan(saved: PositionDomainModel?, mark: BookFinishMark?): QueuedStartPlan =
    queuedStartPlan(saved, mark)
