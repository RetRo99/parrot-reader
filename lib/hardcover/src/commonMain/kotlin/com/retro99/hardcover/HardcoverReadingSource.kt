package com.retro99.hardcover

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookFinishMarksRepository
import com.retro99.books.domain.BookLength
import com.retro99.database.api.books.BookLengthDatabase
import com.retro99.database.api.books.PositionDatabase
import kotlinx.coroutines.flow.first
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Where a book is in its reading, from this phone's own saved place and "mark as finished". */
fun interface HardcoverReadingSource {
    suspend fun of(bookUuid: String): HardcoverReading?
}

/** The same rule every screen uses for "finished" ([BookFinish.isFinished]). Null when the book was never opened. */
@Single(binds = [HardcoverReadingSource::class])
class DefaultHardcoverReadingSource(
    @Provided private val positions: PositionDatabase,
    @Provided private val marks: BookFinishMarksRepository,
    @Provided private val lengths: BookLengthDatabase,
) : HardcoverReadingSource {
    override suspend fun of(bookUuid: String): HardcoverReading? {
        val position = positions.getPositionByBookUuid(bookUuid)
        val progress = position?.totalProgression
        val mark = marks.observe(bookUuid).first()
        if (progress == null && mark == null) return null
        val length = lengths.observeAll().first().firstOrNull { it.bookUuid == bookUuid }
            ?.let { BookLength(words = it.words, backMatterWords = it.backMatterWords, pages = it.pages) }
        val at = position?.let { BookFinish.positionMillis(it.observedAt, it.timestamp, it.updatedAt) }
        val finished = BookFinish.isFinished(progress, mark, at, length)
        return HardcoverReading(progress, finished, if (finished) finishedAtMillis(mark, at) else null)
    }

    companion object {
        /** When a finished book was finished: the hand mark's time, else the time of the saved position that reached the end; null when neither is known. */
        internal fun finishedAtMillis(mark: BookFinishMark?, positionAtMillis: Long?): Long? =
            mark?.takeIf { it.finished && it.atMillis > 0L }?.atMillis ?: positionAtMillis
    }
}
