package com.retro99.reader.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.formatClockTime
import com.retro99.base.nowMillis
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.relativeTimeText
import com.retro99.base.ui.compose.rememberScreenReaderOn
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.books.domain.BookLength
import com.retro99.books.ui.components.localPositionSource
import com.retro99.books.ui.components.positionObservedMillis
import com.retro99.books.ui.components.positionPercentSpoken
import com.retro99.books.ui.components.positionPercentTexts
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.ui.model.PositionSettleUi
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.audiobook_track_number
import resources.translations.position_bar_back_to
import resources.translations.position_bar_back_to_saved
import resources.translations.position_bar_book_clock
import resources.translations.position_bar_book_percent
import resources.translations.position_bar_chapter_title
import resources.translations.position_bar_switch_place
import resources.translations.position_bar_switch_place_a11y
import resources.translations.position_bar_other_place
import resources.translations.position_bar_moved
import resources.translations.position_bar_moved_from
import resources.translations.position_bar_place_detail
import resources.translations.position_bar_saved_place
import resources.translations.position_bar_seconds
import resources.translations.position_bar_undo
import resources.translations.position_bar_undo_a11y
import resources.translations.position_conflict_chapter_only
import resources.translations.statistics_a11y_hours
import resources.translations.statistics_a11y_minutes

/** How long the settle bar waits before it disappears on its own. */
const val POSITION_SETTLE_BAR_MS = 6_000L

/** The single reversible choice shown after settling a conflict or receiving a place while open. */
@Composable
internal fun PositionSettleBar(
    model: PositionSettleUi,
    onSettle: () -> Unit,
    onTimeout: () -> Unit,
    modifier: Modifier = Modifier,
    length: BookLength? = null,
    audiobookTrackCount: Int? = null,
    resolving: Boolean = false,
) {
    val local = model.candidates.localPosition
    val remote = model.candidates.remotePosition
    val localFraction = local.wholeBookFraction()
    val remoteFraction = remote.wholeBookFraction()
    val (localText, remoteText) = positionPercentTexts(
        localFraction ?: remoteFraction ?: 0.0, remoteFraction ?: localFraction ?: 0.0, length,
    )
    val localPercent = localFraction?.let { localText }
    val remotePercent = remoteFraction?.let { remoteText }
    val addPercent = !distinctChapters(local, remote)
    val other = if (model.movedToOther) local else remote
    val currentSource = if (model.movedToOther) model.otherName() else ""
    val otherSource = if (model.movedToOther) localPositionSource(local, model.thisDeviceName, model.remoteName) else model.otherName()
    val otherPlace = positionBarPlace(other, if (model.movedToOther) localPercent else remotePercent, addPercent, audiobookTrackCount)
    val savedPlace = stringResource(StringRes.position_bar_saved_place)
    val destination = if (model.movedToOther) {
        otherPlace?.prefixedWithBackTo() ?: PositionBarPlace(stringResource(StringRes.position_bar_back_to_saved))
    } else otherPlace ?: PositionBarPlace(savedPlace)
    val currentPlace = if (model.movedToOther) {
        positionBarPlace(remote, remotePercent, addPercent, audiobookTrackCount, compact = true) ?: PositionBarPlace(savedPlace)
    } else null
    val outcome = when {
        currentPlace == null -> stringResource(StringRes.position_bar_other_place)
        currentSource.isBlank() -> stringResource(StringRes.position_bar_moved, currentPlace.visible)
        else -> stringResource(StringRes.position_bar_moved_from, currentPlace.visible, currentSource)
    }
    val spokenOutcome = when {
        currentPlace == null -> outcome
        currentSource.isBlank() -> stringResource(StringRes.position_bar_moved, currentPlace.spoken)
        else -> stringResource(StringRes.position_bar_moved_from, currentPlace.spoken, currentSource)
    }
    val shownAt = remember(model) { nowMillis() }
    val elapsed = positionObservedMillis(other)?.takeIf { it <= shownAt }?.let { relativeTimeText(it, shownAt) }.orEmpty()
    val action = stringResource(if (model.movedToOther) StringRes.position_bar_undo else StringRes.position_bar_switch_place)
    val spokenAction = stringResource(
        if (model.movedToOther) StringRes.position_bar_undo_a11y else StringRes.position_bar_switch_place_a11y,
        otherPlace?.spoken ?: savedPlace,
    )
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(18.dp)
    var actionFocused by remember { mutableStateOf(false) }
    val screenReaderOn = rememberScreenReaderOn()
    val accessibilityManager = LocalAccessibilityManager.current
    val timeoutMs = if (eink || isWebPlatform() || actionFocused || resolving || screenReaderOn) null else {
        accessibilityManager?.calculateRecommendedTimeoutMillis(
            POSITION_SETTLE_BAR_MS, containsText = true, containsControls = true,
        ) ?: POSITION_SETTLE_BAR_MS
    }
    val timeout by rememberUpdatedState(onTimeout)
    var attempts by remember(model) { mutableIntStateOf(0) }
    val settle = {
        attempts++
        onSettle()
    }
    LaunchedEffect(model, timeoutMs, attempts) {
        if (timeoutMs != null) {
            delay(timeoutMs)
            timeout()
        }
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = shape,
        color = colors.surface,
        shadowElevation = if (eink) 0.dp else 6.dp,
        border = if (eink) BorderStroke(2.dp, colors.ink) else BorderStroke(1.dp, colors.line),
    ) {
        BoxWithConstraints(Modifier.heightIn(min = 56.dp).padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)) {
            val stacked = LocalDensity.current.fontScale >= 1.5f || maxWidth < 260.dp
            val actionMaxWidth = maxWidth * 0.4f
            Column {
                val sourceStart = if (currentSource.isBlank()) -1 else outcome.lastIndexOf(currentSource)
                Text(
                    text = buildAnnotatedString {
                        append(outcome)
                        if (sourceStart >= 0) addStyle(SpanStyle(color = colors.ink2), sourceStart, sourceStart + currentSource.length)
                    },
                    modifier = Modifier.spokenInsteadOf(outcome, spokenOutcome),
                    color = colors.ink,
                    style = Ember.type.meta.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                )
                if (stacked) {
                    PositionBarDestination(destination, otherSource, elapsed, stacked, Modifier.fillMaxWidth())
                    PositionBarAction(action, spokenAction, !resolving, settle, { actionFocused = it }, Modifier.align(Alignment.End))
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PositionBarDestination(destination, otherSource, elapsed, stacked, Modifier.weight(1f))
                        PositionBarAction(action, spokenAction, !resolving, settle, { actionFocused = it }, Modifier.widthIn(max = actionMaxWidth))
                    }
                }
            }
        }
    }
}

@Composable
private fun PositionBarDestination(place: PositionBarPlace, source: String, age: String, stacked: Boolean, modifier: Modifier) {
    Column(modifier.padding(end = 4.dp)) {
        Text(
            place.visible,
            modifier = Modifier.spokenInsteadOf(place.visible, place.spoken),
            color = Ember.colors.ink,
            style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            maxLines = if (stacked) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (source.isNotBlank() || age.isNotBlank()) {
            val provenance = listOf(source, age).filter { it.isNotBlank() }.joinToString(" · ")
            val style = Ember.type.meta.copy(fontSize = 13.sp)
            if (stacked || source.isBlank() || age.isBlank()) {
                Text(provenance, color = Ember.colors.ink2, style = style, maxLines = if (stacked) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
            } else {
                Row(Modifier.clearAndSetSemantics { contentDescription = provenance }, verticalAlignment = Alignment.CenterVertically) {
                    Text(source, Modifier.weight(1f, fill = false), color = Ember.colors.ink2, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(" · $age", color = Ember.colors.ink2, style = style, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun PositionBarAction(
    label: String, spoken: String, enabled: Boolean, onClick: () -> Unit, onFocus: (Boolean) -> Unit, modifier: Modifier,
) {
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(24.dp)
    Text(
        label,
        color = when {
            eink -> Ember.colors.ink
            enabled -> Ember.colors.accentText
            else -> Ember.colors.ink2
        },
        style = Ember.type.meta.copy(
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            textDecoration = if (eink && enabled) TextDecoration.Underline else null,
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .onFocusEvent { onFocus(it.hasFocus) }
            .emberFocusRing(shape)
            .clip(shape)
            .clickable(enabled = enabled, interactionSource = null, indication = if (eink) null else LocalIndication.current, role = Role.Button) {
                if (enabled) onClick()
            }
            .clearAndSetSemantics {
                contentDescription = spoken
                if (!enabled) disabled()
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
    )
}

private fun Modifier.spokenInsteadOf(visible: String, spoken: String): Modifier =
    if (visible == spoken) this else semantics { contentDescription = spoken }

/** The other place's name as the dialog shows it: its device when known, else its source. */
internal fun PositionSettleUi.otherName(): String =
    candidates.remotePosition.deviceName?.takeIf { it.isNotBlank() } ?: remoteName

internal fun PositionSettleUi.mirror(): PositionSettleUi = copy(movedToOther = !movedToOther)

private data class PositionBarPlace(val visible: String, val spoken: String = visible) {
    @Composable
    fun prefixedWithBackTo() = PositionBarPlace(
        stringResource(StringRes.position_bar_back_to, visible),
        stringResource(StringRes.position_bar_back_to, spoken),
    )
}

@Composable
private fun positionBarPlace(
    position: PositionDomainModel, percent: String?, addPercent: Boolean, audiobookTrackCount: Int?, compact: Boolean = false,
): PositionBarPlace? {
    if (audiobookTrackCount != null) {
        position.bookTimeMs?.takeIf { it >= 0 }?.let { time ->
            return PositionBarPlace(
                stringResource(StringRes.position_bar_book_clock, formatClockTime(time)),
                stringResource(StringRes.position_bar_book_clock, spokenClock(time)),
            )
        }
        val track = position.chapterIndex?.takeIf { it in 0 until audiobookTrackCount }
        val offset = position.audioTimestampMs?.takeIf { it >= 0 }
        if (track != null && offset != null) {
            val name = stringResource(StringRes.audiobook_track_number, track + 1)
            return PositionBarPlace(
                stringResource(StringRes.position_bar_place_detail, name, formatClockTime(offset)),
                stringResource(StringRes.position_bar_place_detail, name, spokenClock(offset)),
            )
        }
    } else {
        val number = position.chapterIndex?.takeIf { it in 0 until Int.MAX_VALUE }
        val title = position.chapterTitle()
        val numbered = number?.let { stringResource(StringRes.position_conflict_chapter_only, it + 1) }
        val chapter = when {
            numbered == null -> title
            title == null || compact || addPercent -> numbered
            title.startsWith(numbered, ignoreCase = true) && title.getOrNull(numbered.length)?.isLetterOrDigit() != true -> title
            else -> stringResource(StringRes.position_bar_chapter_title, numbered, title)
        }
        if (chapter != null) {
            return if (addPercent && percent != null) PositionBarPlace(
                stringResource(StringRes.position_bar_place_detail, chapter, "$percent%"),
                stringResource(StringRes.position_bar_place_detail, chapter, positionPercentSpoken(percent)),
            ) else PositionBarPlace(chapter)
        }
    }
    if (percent != null) return PositionBarPlace(
        stringResource(StringRes.position_bar_book_percent, "$percent%"),
        stringResource(StringRes.position_bar_book_percent, positionPercentSpoken(percent)),
    )
    return null
}

private fun PositionDomainModel.chapterTitle(): String? = locatorTitle?.trim()?.takeIf { it.isNotEmpty() }

private fun distinctChapters(a: PositionDomainModel, b: PositionDomainModel): Boolean {
    val aIndex = a.chapterIndex?.takeIf { it >= 0 }
    val bIndex = b.chapterIndex?.takeIf { it >= 0 }
    if (aIndex != null && bIndex != null) return aIndex != bIndex
    val aTitle = a.chapterTitle()
    val bTitle = b.chapterTitle()
    return aTitle != null && bTitle != null && !aTitle.equals(bTitle, ignoreCase = true)
}

private fun PositionDomainModel.wholeBookFraction(): Double? = totalProgression?.takeIf { it in 0.0..1.0 }
    ?: bookTimeMs?.let { time ->
        totalDurationMs?.takeIf { it > 0 }?.let { duration -> (time.toDouble() / duration).takeIf { it in 0.0..1.0 } }
    }

@Composable
private fun spokenClock(ms: Long): String {
    val seconds = ms / 1_000
    val hours = (seconds / 3_600).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val minutes = (seconds / 60 % 60).toInt()
    val remainder = (seconds % 60).toInt()
    return listOfNotNull(
        if (hours > 0) pluralStringResource(PluralRes.statistics_a11y_hours, hours, hours) else null,
        if (minutes > 0) pluralStringResource(PluralRes.statistics_a11y_minutes, minutes, minutes) else null,
        if (remainder > 0 || hours == 0 && minutes == 0) pluralStringResource(PluralRes.position_bar_seconds, remainder, remainder) else null,
    ).joinToString(" ")
}
