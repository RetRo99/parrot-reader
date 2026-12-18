package com.retro99.reader.ui.tts

import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

internal fun isAutomaticCompletionLastNight(
    completedAtMs: Long,
    nowMs: Long,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
): Boolean {
    if (nowMs < completedAtMs) return false
    val completed = Instant.fromEpochMilliseconds(completedAtMs).toLocalDateTime(timeZone)
    val timeOfDay = completed.time.toMillisecondOfDay()
    val nightStart = 18 * 3_600_000
    val morningEnd = 6 * 3_600_000
    if (timeOfDay < nightStart && timeOfDay > morningEnd) return false
    val noonDate = if (timeOfDay >= nightStart) completed.date.plus(1, DateTimeUnit.DAY) else completed.date
    return nowMs <= LocalDateTime(noonDate, LocalTime(12, 0)).toInstant(timeZone).toEpochMilliseconds()
}

/** The night a completion belongs to, as `yyyy-MM-dd`: from 18:00 it is the next day's night. */
internal fun automaticPreparationNightKey(
    completedAtMs: Long,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
): String {
    val completed = Instant.fromEpochMilliseconds(completedAtMs).toLocalDateTime(timeZone)
    return (if (completed.hour >= 18) completed.date.plus(1, DateTimeUnit.DAY) else completed.date).toString()
}
