package com.retro99.statistics.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.formatMediumDate
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberSheetTitle
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.compose.EmberStepper
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.ReadingGoalsProgress
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.statistics_goals_behind
import resources.translations.statistics_goals_books
import resources.translations.statistics_goals_books_a11y
import resources.translations.statistics_goals_books_count
import resources.translations.statistics_goals_books_reached
import resources.translations.statistics_goals_books_title
import resources.translations.statistics_goals_books_to_go
import resources.translations.statistics_goals_daily_a11y
import resources.translations.statistics_goals_daily_label
import resources.translations.statistics_goals_status_daily
import resources.translations.statistics_goals_daily_reached_a11y
import resources.translations.statistics_goals_edit
import resources.translations.statistics_goals_empty
import resources.translations.statistics_goals_eyebrow
import resources.translations.statistics_goals_fewer_books
import resources.translations.statistics_goals_fewer_minutes
import resources.translations.statistics_goals_minutes
import resources.translations.statistics_goals_more_books
import resources.translations.statistics_goals_more_minutes
import resources.translations.statistics_goals_none_title
import resources.translations.statistics_goals_off
import resources.translations.statistics_goals_on_track
import resources.translations.statistics_goals_reached_meta
import resources.translations.statistics_goals_reached_title
import resources.translations.statistics_goals_ring_of
import resources.translations.statistics_goals_save
import resources.translations.statistics_goals_set
import resources.translations.statistics_goals_sheet_subtitle
import resources.translations.statistics_goals_sheet_title
import resources.translations.statistics_goals_to_go
import resources.translations.statistics_goals_today
import resources.translations.statistics_goals_week
import resources.translations.statistics_goals_yearly_label
import resources.translations.statistics_goals_status_on
import com.retro99.base.ui.compose.clipFill

/** Stepper ranges and the values a goal starts at when switched on (design: GoalSet). */
internal val DAILY_MINUTES_RANGE = 5..240
internal const val DAILY_MINUTES_STEP = 5
internal val BOOKS_PER_YEAR_RANGE = 1..365
private const val DEFAULT_DAILY_MINUTES = 20
private const val DEFAULT_BOOKS_PER_YEAR = 12

/** The Statistics screen's goals card: progress when a goal is set, else an invitation to set one. */
@Composable
internal fun ReadingGoalsCard(
    progress: ReadingGoalsProgress?,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EmberCard(modifier = modifier, contentPadding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(StringRes.statistics_goals_eyebrow).uppercase(),
                style = Ember.type.eyebrow.copy(fontSize = if (Ember.style.isEink) 13.sp else 11.sp),
                color = Ember.colors.accentText,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (progress != null) {
                EmberButton(
                    text = stringResource(StringRes.statistics_goals_edit),
                    onClick = onEdit,
                    style = EmberButtonStyle.Text,
                    compact = true,
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        if (progress == null) {
            NoGoalYet(onEdit)
        } else {
            ReadingGoalsProgressRows(progress, Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun NoGoalYet(onSet: () -> Unit) {
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.size(36.dp).clipFill(Ember.colors.navActive, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Flag, contentDescription = null, tint = readableOnNavActive(Ember.colors, Ember.colors.softInk), modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(StringRes.statistics_goals_none_title), style = Ember.type.cardTitle, color = Ember.colors.ink)
            Text(
                stringResource(StringRes.statistics_goals_empty),
                style = Ember.type.meta,
                color = Ember.colors.ink2,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    EmberButton(
        text = stringResource(StringRes.statistics_goals_set),
        onClick = onSet,
        style = EmberButtonStyle.Soft,
        compact = true,
        modifier = Modifier.padding(top = 12.dp),
    )
}

/**
 * The goals that are on: the daily ring, then books this year. The streak sheet passes
 * [showWeek] to add how many days this week reached the daily goal.
 */
@Composable
internal fun ReadingGoalsProgressRows(
    progress: ReadingGoalsProgress,
    modifier: Modifier = Modifier,
    showWeek: Boolean = false,
) {
    val goals = progress.goals
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (goals.dailyMinutes > 0) {
            DailyGoal(progress)
            if (showWeek) {
                Text(
                    text = stringResource(StringRes.statistics_goals_week, progress.dailyGoalDaysThisWeek),
                    style = Ember.type.meta,
                    color = Ember.colors.ink2,
                )
            }
        }
        if (goals.dailyMinutes > 0 && goals.booksPerYear > 0) {
            HorizontalDivider(thickness = Ember.style.border, color = Ember.colors.line)
        }
        if (goals.booksPerYear > 0) BooksGoal(progress)
    }
}

@Composable
private fun DailyGoal(progress: ReadingGoalsProgress) {
    val minutes = (progress.todayMs / 60_000L).toInt()
    val target = progress.goals.dailyMinutes
    val toGo = (target - minutes).coerceAtLeast(0)
    val reached = progress.dailyGoalMet
    val description = if (reached) {
        stringResource(StringRes.statistics_goals_daily_reached_a11y, minutes, target)
    } else {
        stringResource(StringRes.statistics_goals_daily_a11y, minutes, target, toGo)
    }
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = description
            role = Role.Image
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        GoalRing(fraction = if (reached) 1f else minutes.toFloat() / target) {
            if (reached) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = Ember.colors.success, modifier = Modifier.size(32.dp))
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$minutes", style = Ember.type.cardTitle.copy(fontSize = 22.sp), color = Ember.colors.ink)
                    Text(
                        stringResource(StringRes.statistics_goals_ring_of, target),
                        style = Ember.type.meta.copy(fontSize = if (Ember.style.isEink) 13.sp else 11.sp),
                        color = Ember.colors.ink2,
                    )
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = if (reached) {
                    stringResource(StringRes.statistics_goals_reached_title)
                } else {
                    pluralStringResource(PluralRes.statistics_goals_to_go, toGo, toGo)
                },
                style = Ember.type.cardTitle,
                color = Ember.colors.ink,
            )
            Text(
                text = if (reached) {
                    stringResource(StringRes.statistics_goals_reached_meta, minutes, target)
                } else {
                    stringResource(StringRes.statistics_goals_today, minutes, target)
                },
                style = if (reached) Ember.type.meta.copy(fontWeight = FontWeight.Bold) else Ember.type.meta,
                color = if (reached) Ember.colors.success else Ember.colors.ink2,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** 88dp ring, accent arc on the track from twelve o'clock. */
@Composable
private fun GoalRing(fraction: Float, centre: @Composable () -> Unit) {
    val track = Ember.colors.track
    val accent = Ember.colors.accent
    val strokeDp = if (Ember.style.isEink) 10.dp else 8.dp
    Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(88.dp)) {
            val stroke = strokeDp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val topLeft = Offset(inset, inset)
            drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            val sweep = 360f * fraction.coerceIn(0f, 1f)
            if (sweep > 0f) drawArc(accent, -90f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        centre()
    }
}

@Composable
private fun BooksGoal(progress: ReadingGoalsProgress) {
    val finished = progress.booksFinishedThisYear
    val target = progress.goals.booksPerYear
    val reached = progress.booksToGo == 0
    val status = stringResource(
        when {
            reached -> StringRes.statistics_goals_books_reached
            progress.booksOnTrack -> StringRes.statistics_goals_on_track
            else -> StringRes.statistics_goals_behind
        },
    )
    val description = stringResource(StringRes.statistics_goals_books_a11y, finished, target, status.removePrefix("✓ "))
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row {
            Text(
                stringResource(StringRes.statistics_goals_books_title, progress.year),
                style = Ember.type.label,
                color = Ember.colors.ink,
                modifier = Modifier.weight(1f),
            )
            Text(stringResource(StringRes.statistics_goals_books_count, finished, target), style = Ember.type.label, color = Ember.colors.ink)
        }
        EmberProgress(
            progress = finished.toFloat() / target,
            height = if (Ember.style.isEink) 8.dp else 4.dp,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = if (reached) status else stringResource(StringRes.statistics_goals_books_to_go, status, progress.booksToGo, formatMediumDate(progress.year, 12, 31)),
            style = if (reached) Ember.type.meta.copy(fontWeight = FontWeight.Bold) else Ember.type.meta,
            color = if (reached) Ember.colors.success else Ember.colors.ink2,
        )
    }
}

/** GoalSet: a switch and stepper per goal. Nothing is saved until Save; both off clears the goals. */
@Composable
internal fun ReadingGoalsSheet(
    goals: ReadingGoals,
    year: Int,
    onSave: (ReadingGoals) -> Unit,
    onDismiss: () -> Unit,
) {
    var dailyOn by remember { mutableStateOf(goals.dailyMinutes > 0) }
    var minutes by remember { mutableIntStateOf(goals.dailyMinutes.takeIf { it > 0 }?.coerceIn(DAILY_MINUTES_RANGE) ?: DEFAULT_DAILY_MINUTES) }
    var booksOn by remember { mutableStateOf(goals.booksPerYear > 0) }
    var books by remember { mutableIntStateOf(goals.booksPerYear.takeIf { it > 0 }?.coerceIn(BOOKS_PER_YEAR_RANGE) ?: DEFAULT_BOOKS_PER_YEAR) }
    val off = stringResource(StringRes.statistics_goals_off)
    EmberBottomSheet(
        onDismiss = onDismiss,
        footer = {
            EmberButton(
                text = stringResource(StringRes.statistics_goals_save),
                onClick = {
                    onSave(ReadingGoals(dailyMinutes = if (dailyOn) minutes else 0, booksPerYear = if (booksOn) books else 0))
                },
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp).padding(top = 14.dp, bottom = 20.dp),
            )
        },
    ) {
        EmberSheetTitle(stringResource(StringRes.statistics_goals_sheet_title), Modifier.padding(horizontal = 24.dp).padding(top = 4.dp))
        Text(
            stringResource(StringRes.statistics_goals_sheet_subtitle),
            style = Ember.type.meta,
            color = Ember.colors.ink2,
            modifier = Modifier.padding(horizontal = 24.dp).padding(top = 4.dp, bottom = 16.dp),
        )
        EmberGroupCard(Modifier.padding(horizontal = 4.dp)) {
            EmberSwitchRow(
                title = stringResource(StringRes.statistics_goals_daily_label),
                subtitle = if (dailyOn) stringResource(StringRes.statistics_goals_status_daily) else off,
                checked = dailyOn,
                onCheckedChange = { dailyOn = it },
            )
            if (dailyOn) {
                EmberStepper(
                    label = null,
                    value = stringResource(StringRes.statistics_goals_minutes, minutes),
                    canDecrease = minutes > DAILY_MINUTES_RANGE.first,
                    canIncrease = minutes < DAILY_MINUTES_RANGE.last,
                    onDecrease = { minutes = (minutes - DAILY_MINUTES_STEP).coerceIn(DAILY_MINUTES_RANGE) },
                    onIncrease = { minutes = (minutes + DAILY_MINUTES_STEP).coerceIn(DAILY_MINUTES_RANGE) },
                    decreaseLabel = stringResource(StringRes.statistics_goals_fewer_minutes),
                    increaseLabel = stringResource(StringRes.statistics_goals_more_minutes),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                )
            }
        }
        EmberGroupCard(Modifier.padding(horizontal = 4.dp).padding(top = 12.dp)) {
            EmberSwitchRow(
                title = stringResource(StringRes.statistics_goals_yearly_label),
                subtitle = if (booksOn) stringResource(StringRes.statistics_goals_status_on) else off,
                checked = booksOn,
                onCheckedChange = { booksOn = it },
            )
            if (booksOn) {
                EmberStepper(
                    label = null,
                    value = pluralStringResource(PluralRes.statistics_goals_books, books, books),
                    canDecrease = books > BOOKS_PER_YEAR_RANGE.first,
                    canIncrease = books < BOOKS_PER_YEAR_RANGE.last,
                    onDecrease = { books-- },
                    onIncrease = { books++ },
                    decreaseLabel = stringResource(StringRes.statistics_goals_fewer_books),
                    increaseLabel = stringResource(StringRes.statistics_goals_more_books),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                )
            }
        }
    }
}
