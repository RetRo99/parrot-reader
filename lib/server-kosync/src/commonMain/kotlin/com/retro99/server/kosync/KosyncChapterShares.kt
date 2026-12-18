package com.retro99.server.kosync

import com.github.michaelbull.result.get
import com.retro99.epub.api.EpubSpineReader
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.math.ceil

/** Where a place in a chapter lies in the whole book, so it can be compared with Parrot's own places. */
fun interface KosyncChapterShares {
    /** The share 0..1 of the book before the place at [progression] of chapter [href]; null when it cannot be worked out. */
    suspend fun totalProgression(filePath: String, href: String, progression: Double): Double?

    companion object {
        val None = KosyncChapterShares { _, _, _ -> null }
    }
}

/**
 * The share Parrot's own reader gives the same place (QA-BUG-0205): Readium counts one position per 1024 bytes of each
 * reading-order file as stored in the archive (at least one), and the navigator reports a place in a file by the position
 * at `ceil(progression * (count - 1))`, so a place is `(positions before the file + that index) / all positions`
 * (EpubPositionsService, EpubNavigatorFragment, readium 3.4.0). The file lengths are read from the archive's directory
 * without opening a reader, so the 5-point and 1% "same place" tests compare like with like. A chapter outside the reading
 * order (a `linear="no"` one) has no position in Readium either: null.
 */
@Single(binds = [KosyncChapterShares::class])
class ReadiumPositionShares(
    @Provided private val spine: EpubSpineReader,
) : KosyncChapterShares {

    override suspend fun totalProgression(filePath: String, href: String, progression: Double): Double? {
        val files = spine.readReadingOrderEntryLengths(filePath).get() ?: return null
        val at = files.indexOfFirst { it.first == href }
        if (at < 0) return null
        val counts = files.map { (_, length) -> ceil(length / 1024.0).toInt().coerceAtLeast(1) }
        val position = counts.take(at).sum() + ceil(progression.coerceIn(0.0, 1.0) * (counts[at] - 1)).toInt()
        return (position.toDouble() / counts.sum()).coerceIn(0.0, 1.0)
    }
}
