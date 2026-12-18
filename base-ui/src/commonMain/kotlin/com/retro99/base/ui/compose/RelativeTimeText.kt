package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import com.retro99.base.TimeAgo
import com.retro99.base.nowMillis
import com.retro99.base.timeAgo
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.catalogue_just_now
import resources.translations.catalogue_time_days_ago
import resources.translations.catalogue_time_hours_ago
import resources.translations.catalogue_time_minutes_ago
import resources.translations.catalogue_time_on_date
import resources.translations.catalogue_time_yesterday

/** "just now", "5 min ago", "2 h ago", "yesterday", "3 days ago" or "on Oct 14": [timeAgo] in words. */
@Composable
fun relativeTimeText(epochMillis: Long, nowEpochMillis: Long = nowMillis()): String =
    timeAgoText(timeAgo(epochMillis, nowEpochMillis))

@Composable
fun timeAgoText(ago: TimeAgo): String = when (ago) {
    TimeAgo.JustNow -> stringResource(StringRes.catalogue_just_now)
    is TimeAgo.Minutes -> stringResource(StringRes.catalogue_time_minutes_ago, ago.count)
    is TimeAgo.Hours -> stringResource(StringRes.catalogue_time_hours_ago, ago.count)
    TimeAgo.Yesterday -> stringResource(StringRes.catalogue_time_yesterday)
    is TimeAgo.Days -> stringResource(StringRes.catalogue_time_days_ago, ago.count)
    is TimeAgo.OnDate -> stringResource(StringRes.catalogue_time_on_date, ago.date)
}
