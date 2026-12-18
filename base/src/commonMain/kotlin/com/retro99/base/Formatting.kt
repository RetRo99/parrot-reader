package com.retro99.base

/**
 * The one place a reading fraction becomes a percentage.
 *
 * Every surface that shows how far a book has been read (library rows, book details, the
 * continue-reading card, the reader, position cards, saved-item exports) uses this, so no two of
 * them can round the same fraction differently. Floors, so "71%" stays until the book has truly
 * reached 72%, and clamps, so a fraction outside 0.0..1.0 never shows as a negative or over 100%.
 */
fun progressPercentOf(totalProgression: Double?): Int =
    ((totalProgression ?: 0.0).coerceIn(0.0, 1.0) * 100).toInt()

/** A media position or length as a clock: "4:12:08", or "3:05" under an hour. */
fun formatClockTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0) / 1000
    val hours = totalSeconds / 3600
    val minutes = totalSeconds % 3600 / 60
    val seconds = (totalSeconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$seconds" else "$minutes:$seconds"
}

/** A time left or a length, as every screen says it: under a minute, minutes, or hours and minutes. */
sealed interface TimeLeft {
    data object UnderMinute : TimeLeft
    data class Minutes(val minutes: Int) : TimeLeft
    data class Hours(val hours: Int, val minutes: Int) : TimeLeft
}

/** [minutes] already rounded as the surface rounds (down for a measured time); 0 or less is under a minute. */
fun timeLeftOf(minutes: Int): TimeLeft = when {
    minutes <= 0 -> TimeLeft.UnderMinute
    minutes >= 60 -> TimeLeft.Hours(minutes / 60, minutes % 60)
    else -> TimeLeft.Minutes(minutes)
}

/** [timeLeftOf] for a measured time in [ms], rounded down: "59 min" until the hour is really there. */
fun timeLeftOfMs(ms: Long): TimeLeft = timeLeftOf((ms.coerceAtLeast(0) / 60_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())

/**
 * A playback speed's number as every screen writes it, before its "×": "1", "1.25", "0.8".
 * Rounded to hundredths, so a computed 1.1500001 still reads "1.15".
 */
fun formatPlaybackRate(rate: Double): String {
    val hundredths = kotlin.math.round(rate * 100).toLong()
    return if (hundredths % 100 == 0L) "${hundredths / 100}" else (hundredths / 100.0).toString().trimEnd('0')
}

/**
 * A size in bytes as every screen writes it: "0 B", "918 KB", "24.8 MB", "1 GB". Binary units,
 * because the storage limits are set in them (1 GB is 1024 MB), one decimal with ".0" dropped.
 */
fun formatByteSize(bytes: Long): String {
    val value = bytes.coerceAtLeast(0)
    if (value < 1024) return "$value B"
    var unit = 0
    var divisor = 1024L
    // Rounded before the unit is picked, so 1023.96 KB is "1 MB", never "1024 KB".
    while (unit < BYTE_UNITS.lastIndex && tenthsOf(value, divisor) >= 10_240) {
        divisor *= 1024
        unit++
    }
    val tenths = tenthsOf(value, divisor)
    val number = if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
    return "$number ${BYTE_UNITS[unit]}"
}

private val BYTE_UNITS = listOf("KB", "MB", "GB")

private fun tenthsOf(value: Long, divisor: Long): Long = (value * 10 + divisor / 2) / divisor
