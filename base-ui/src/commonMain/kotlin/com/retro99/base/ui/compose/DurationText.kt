package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import com.retro99.base.TimeLeft
import com.retro99.base.timeLeftOfMs
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_duration_hours
import resources.translations.book_detail_duration_minutes
import resources.translations.duration_under_minute

/** A length or a time left, rounded down: "1 h 5 min", "5 min" or "<1 min". */
@Composable
fun durationText(millis: Long): String = when (val time = timeLeftOfMs(millis)) {
    TimeLeft.UnderMinute -> stringResource(StringRes.duration_under_minute)
    is TimeLeft.Minutes -> stringResource(StringRes.book_detail_duration_minutes, time.minutes)
    is TimeLeft.Hours -> stringResource(StringRes.book_detail_duration_hours, time.hours, time.minutes)
}
