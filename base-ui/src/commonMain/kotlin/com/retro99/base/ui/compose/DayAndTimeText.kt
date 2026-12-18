package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import com.retro99.base.CalendarDateLabel
import com.retro99.base.calendarDateLabel
import com.retro99.base.formatRecentDate
import com.retro99.base.formatTimeOfDay
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.recap_today
import resources.translations.recap_yesterday

/**
 * "Today", "Yesterday" or "Oct 14" (with the year when it is another year), then the time of
 * day as the device's clock writes it when [withTime]: "Yesterday, 2:05 PM".
 */
@Composable
fun dayAndTimeText(epochMillis: Long, withTime: Boolean = true): String {
    val day = when (calendarDateLabel(epochMillis)) {
        CalendarDateLabel.Today -> stringResource(StringRes.recap_today)
        CalendarDateLabel.Yesterday -> stringResource(StringRes.recap_yesterday)
        is CalendarDateLabel.Medium -> formatRecentDate(epochMillis)
    }
    return if (withTime) "$day, ${formatTimeOfDay(epochMillis)}" else day
}
