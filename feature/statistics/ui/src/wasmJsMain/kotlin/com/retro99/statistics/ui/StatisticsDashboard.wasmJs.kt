package com.retro99.statistics.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.emberFocusRing
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.wideContentMaxWidth
import com.retro99.statistics.domain.model.StatisticsOverview
import com.retro99.statistics.domain.model.StatisticsPeriod
import com.retro99.statistics.ui.model.ReadingStatisticsUiModel
import com.retro99.translations.StringRes
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.stringResource
import resources.translations.statistics_glance_all_time
import resources.translations.statistics_glance_avg_session
import resources.translations.statistics_glance_avg_session_name
import resources.translations.statistics_glance_books_opened_name
import resources.translations.statistics_glance_sessions_name
import resources.translations.statistics_heatmap_summary
import resources.translations.statistics_glance_this_month
import resources.translations.statistics_glance_today

// The web's Statistics on a wide window (docs/web-ideas-mockups.txt, idea 8): totals in a row,
// every day of the year, and the shared cards side by side. Narrower windows keep the shared layout.
internal actual val wideStatisticsLayout: StatisticsLayout? = { viewState, stats, showBack, dispatch ->
    StatisticsDashboard(viewState, stats, showBack, dispatch)
}

@Composable
private fun StatisticsDashboard(
    viewState: StatisticsViewState,
    stats: ReadingStatisticsUiModel,
    showBack: Boolean,
    dispatch: IntentDispatcher<StatisticsIntent>,
) {
    val overview = viewState.overview
    val side = Modifier.padding(horizontal = 24.dp) // QA-BUG-2401: one 24dp gutter, as Settings has
    val dashboardScroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(dashboardScroll).centredMaxWidth(wideContentMaxWidth).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                StatisticsHeader(showBack, onBack = { dispatch(StatisticsIntent.OnBackClicked) }, modifier = Modifier.weight(1f))
                PeriodSwitch(
                    selected = viewState.range,
                    onSelected = { range -> dispatch(StatisticsIntent.OnRangeSelected(range)) },
                    modifier = side.width(420.dp),
                )
            }
            if (viewState.error != null) {
                StatisticsLoadErrorContent(onRetry = { dispatch(StatisticsIntent.OnRefresh) }, modifier = Modifier.fillMaxWidth())
            }
            if (overview == null) return@Column
            if (overview.totalSessions == 0) StatisticsEmptyHint(side) else Totals(overview, stats.totalBooksRead, dispatch, side)
            YearOfDays(overview, side) { dispatch(StatisticsIntent.OnCurrentStreakClicked) }
            ReadingGoalsCard(
                progress = overview.goals,
                onEdit = { dispatch(StatisticsIntent.OnEditGoals) },
                modifier = side,
            )
            Row(side.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ReadingTimeCard(
                    overview = overview,
                    selectedBucketIndex = viewState.selectedBucketIndex,
                    onBucketSelected = { index -> dispatch(StatisticsIntent.OnBucketSelected(index)) },
                    modifier = Modifier.weight(2f).fillMaxHeight(),
                )
                StreakCard(
                    overview = overview,
                    onClick = { dispatch(StatisticsIntent.OnCurrentStreakClicked) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
            ReadingRhythmCard(rhythm = overview.rhythm, modifier = side)
        }
        EmberScrollbar(dashboardScroll)
    }
}

/** The shared glance card's six numbers, one tile each, with the same taps. */
@Composable
private fun Totals(
    overview: StatisticsOverview,
    booksRead: Long,
    dispatch: IntentDispatcher<StatisticsIntent>,
    modifier: Modifier,
) {
    Row(modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TimeTile(overview.todayMs, stringResource(StringRes.statistics_glance_today)) {
            dispatch(StatisticsIntent.OnPeriodClicked(StatisticsPeriod.TODAY))
        }
        TimeTile(overview.monthMs, stringResource(StringRes.statistics_glance_this_month)) {
            dispatch(StatisticsIntent.OnPeriodClicked(StatisticsPeriod.MONTH))
        }
        TimeTile(overview.allTimeMs, stringResource(StringRes.statistics_glance_all_time)) {
            dispatch(StatisticsIntent.OnPeriodClicked(StatisticsPeriod.TOTAL))
        }
        Tile(booksRead.toString(), booksOpenedLabel(booksRead), null, stringResource(StringRes.statistics_glance_books_opened_name)) {
            dispatch(StatisticsIntent.OnBooksReadClicked)
        }
        Tile(overview.totalSessions.toString(), sessionsLabel(overview.totalSessions), null, stringResource(StringRes.statistics_glance_sessions_name)) {
            dispatch(StatisticsIntent.OnTotalSessionsClicked)
        }
        TimeTile(overview.averageSessionMs, stringResource(StringRes.statistics_glance_avg_session), stringResource(StringRes.statistics_glance_avg_session_name), onClick = null)
    }
}

@Composable
private fun RowScope.TimeTile(ms: Long, label: String, spokenLabel: String = label, onClick: (() -> Unit)?) =
    Tile(formatReadingTime(ms), label, spokenReadingTime(ms), spokenLabel, onClick)

@Composable
private fun RowScope.Tile(value: String, label: String, spokenValue: String?, spokenLabel: String = label, onClick: (() -> Unit)?) =
    EmberCard(Modifier.weight(1f).fillMaxHeight(), onClick = onClick, contentPadding = 6.dp) {
        GlanceCell(value = value, label = label, onClick = null, spokenValue = spokenValue, spokenLabel = spokenLabel)
    }

/** This calendar year, a column per week and a square per day; read days in the accent. */
@Composable
private fun YearOfDays(overview: StatisticsOverview, modifier: Modifier, onOpenCalendar: () -> Unit) {
    val colors = Ember.colors
    val year = overview.today.year
    val firstDay = LocalDate(year, 1, 1)
    // Weeks start on the locale's first day, as on the streak card.
    val weekStart = overview.currentWeekStart.dayOfWeek.isoDayNumber
    val gridStart = firstDay.minus((firstDay.dayOfWeek.isoDayNumber - weekStart + 7) % 7, DateTimeUnit.DAY)
    val days = remember(gridStart) {
        generateSequence(gridStart) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it.year <= year }.toList()
    }
    val weeks = (days.size + 6) / 7
    val readThisYear = overview.readDays.count { it.year == year }
    var hovered by remember { mutableStateOf<LocalDate?>(null) }
    val summary = "$year · ${dayCount(readThisYear)}"
    val spokenSummary = stringResource(StringRes.statistics_heatmap_summary, year, dayCount(readThisYear))

    EmberCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = summary.uppercase(),
                style = Ember.type.eyebrow.copy(fontSize = 12.sp),
                color = colors.accentText,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            hovered?.let { day ->
                Text(
                    text = listOf(day.weekdayLabel(), dayState(day in overview.readDays, day == overview.today))
                        .filter { it.isNotEmpty() }.joinToString(" · "),
                    style = Ember.type.meta,
                    color = colors.ink2,
                )
            }
        }
        val read = colors.accent
        val unread = colors.track
        val ring = colors.ink
        Canvas(
            Modifier
                .padding(top = 12.dp)
                .fillMaxWidth()
                .aspectRatio(weeks / 7f)
                // One Tab stop for the whole year, no per-day focus; the web gives Tab stops to buttons only,
                // so it is one, opening the streak calendar of read days.
                .emberFocusRing(RoundedCornerShape(4.dp))
                .clickable(role = Role.Button, onClick = onOpenCalendar)
                .clearAndSetSemantics { contentDescription = spokenSummary }
                .pointerInput(gridStart) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val at = event.changes.first().position
                            val cell = size.width.toFloat() / weeks
                            val index = (at.x / cell).toInt() * 7 + (at.y / cell).toInt()
                            hovered = days.getOrNull(index)
                                ?.takeIf { event.type != PointerEventType.Exit && it.year == year && it <= overview.today }
                        }
                    }
                },
        ) {
            val cell = size.width / weeks
            val gap = cell * 0.18f
            days.forEachIndexed { index, day ->
                if (day.year != year) return@forEachIndexed
                val topLeft = Offset((index / 7) * cell + gap / 2, (index % 7) * cell + gap / 2)
                val square = Size(cell - gap, cell - gap)
                val corner = CornerRadius(cell * 0.2f)
                when {
                    // The rest of the year as outlines, like the streak card's days to come.
                    day > overview.today -> drawRoundRect(unread, topLeft, square, corner, style = Stroke(width = 1.dp.toPx()))
                    else -> drawRoundRect(if (day in overview.readDays) read else unread, topLeft, square, corner)
                }
                if (day == overview.today) drawRoundRect(ring, topLeft, square, corner, style = Stroke(width = 1.5.dp.toPx()))
            }
        }
    }
}
