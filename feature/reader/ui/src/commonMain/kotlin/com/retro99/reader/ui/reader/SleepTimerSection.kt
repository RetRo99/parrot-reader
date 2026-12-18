package com.retro99.reader.ui.reader

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.reader.ui.playback.SleepTimer
import org.koin.mp.KoinPlatform
import androidx.compose.runtime.collectAsState
import com.retro99.base.ui.compose.clipFill
import com.retro99.reader.ui.playback.SleepTimer.Companion.MS_PER_MINUTE
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_cancel
import resources.translations.reader_audio_sleep_end_of_chapter
import resources.translations.reader_audio_sleep_minutes
import resources.translations.reader_audio_sleep_off
import resources.translations.reader_audio_sleep_remaining
import resources.translations.reader_audio_sleep_timer
import resources.translations.sleep_timer_add_minutes
import resources.translations.sleep_timer_custom
import resources.translations.sleep_timer_fade_out
import resources.translations.sleep_timer_fade_out_sub
import resources.translations.sleep_timer_custom_message
import resources.translations.sleep_timer_start

internal const val SLEEP_SHORT_MINUTES = 15
internal const val SLEEP_LONG_MINUTES = 30
internal const val SLEEP_EXTEND_MINUTES = 5
private const val LARGE_FONT_SCALE = 1.3f

internal enum class SleepChip { OFF, SHORT, LONG, END_OF_CHAPTER, CUSTOM }

/** The choice the section marks for the timer running now. */
internal fun sleepChipFor(remainingMs: Long?, chosenMs: Long?, atChapterEnd: Boolean): SleepChip = when {
    atChapterEnd -> SleepChip.END_OF_CHAPTER
    remainingMs == null -> SleepChip.OFF
    chosenMs == SLEEP_SHORT_MINUTES * MS_PER_MINUTE -> SleepChip.SHORT
    chosenMs == SLEEP_LONG_MINUTES * MS_PER_MINUTE -> SleepChip.LONG
    else -> SleepChip.CUSTOM
}

/**
 * The sleep timer's choices, the same in every player: presets, the reader's own minutes, the
 * time left, and more time. [onChapterEnd] is null where there are no chapters to end on.
 */
@Composable
internal fun SleepTimerSection(
    remainingMs: Long?,
    chosenMs: Long?,
    atChapterEnd: Boolean,
    pausesInMs: Long?,
    customMinutes: Int,
    isEink: Boolean,
    onStart: (durationMs: Long) -> Unit,
    onCustom: (minutes: Int) -> Unit,
    onExtend: () -> Unit,
    onCancel: () -> Unit,
    onChapterEnd: (() -> Unit)? = null,
    /** False where the sheet's own title already says "Sleep timer". */
    showLabel: Boolean = true,
    /** False where the fade-out switch sits elsewhere (the Listening sheet's More row). */
    showFadeOut: Boolean = true,
) {
    val colors = Ember.colors
    // From the timer itself, so a reopen marks the running timer's choice (round 3, finding 9).
    val selected = sleepChipFor(remainingMs, chosenMs, atChapterEnd)
    var askingMinutes by remember { mutableStateOf(false) }
    if (showLabel) {
        Text(
            stringResource(StringRes.reader_audio_sleep_timer).uppercase(),
            color = colors.ink2,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
    }
    val largeFont = LocalDensity.current.fontScale > LARGE_FONT_SCALE
    // Two chips a row at large font scales: more in a row cut "End of chapter" mid-word (RA-15).
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        maxItemsInEachRow = if (largeFont) 2 else if (onChapterEnd != null) 3 else 4,
    ) {
        val customLabel = stringResource(StringRes.sleep_timer_custom)
        val runningCustom = chosenMs?.let { ms -> stringResource(StringRes.reader_audio_sleep_minutes, (ms / MS_PER_MINUTE).toInt()) }
        val chips = listOfNotNull(
            SleepChip.OFF to stringResource(StringRes.reader_audio_sleep_off),
            SleepChip.SHORT to stringResource(StringRes.reader_audio_sleep_minutes, SLEEP_SHORT_MINUTES),
            SleepChip.LONG to stringResource(StringRes.reader_audio_sleep_minutes, SLEEP_LONG_MINUTES),
            (SleepChip.END_OF_CHAPTER to stringResource(StringRes.reader_audio_sleep_end_of_chapter)).takeIf { onChapterEnd != null },
            SleepChip.CUSTOM to if (selected == SleepChip.CUSTOM && runningCustom != null) runningCustom else customLabel,
        )
        chips.forEach { (chip, text) ->
            val isSelected = selected == chip
            val fill = if (isEink) colors.ink else colors.accent
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clipFill(if (isSelected) fill else Color.Transparent, CircleShape)
                    .border(
                        if (isEink) 2.dp else 1.dp,
                        if (isSelected) fill else if (isEink) colors.line else colors.chipBorder,
                        CircleShape,
                    )
                    .selectable(selected = isSelected, role = Role.RadioButton) {
                        when (chip) {
                            SleepChip.OFF -> onCancel()
                            SleepChip.SHORT -> onStart(SLEEP_SHORT_MINUTES * MS_PER_MINUTE)
                            SleepChip.LONG -> onStart(SLEEP_LONG_MINUTES * MS_PER_MINUTE)
                            SleepChip.END_OF_CHAPTER -> onChapterEnd?.invoke()
                            SleepChip.CUSTOM -> askingMinutes = true
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                // Wraps at large font scales instead of clipping mid-word (RA-15); the chip grows.
                Text(
                    text,
                    color = if (!isSelected) colors.ink else if (isEink) colors.surface else colors.onAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    // One line at normal font sizes: "End of ch." shrinks a little at 320 rather than wrap.
                    maxLines = if (largeFont) Int.MAX_VALUE else 1,
                    autoSize = if (largeFont) null else TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 14.sp),
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
    pausesInMs?.let { left ->
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(StringRes.reader_audio_sleep_remaining, formatSleepTimerLabel(left)),
                color = colors.ink2,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            if (remainingMs != null) {
                EmberButton(
                    stringResource(StringRes.sleep_timer_add_minutes, SLEEP_EXTEND_MINUTES),
                    onExtend,
                    style = EmberButtonStyle.Text,
                )
            }
        }
    }
    if (showFadeOut) SleepFadeOutRow()
    if (askingMinutes) {
        SleepTimerDurationDialog(
            title = stringResource(StringRes.reader_audio_sleep_timer),
            message = stringResource(StringRes.sleep_timer_custom_message),
            confirmLabel = stringResource(StringRes.sleep_timer_start),
            dismissLabel = stringResource(StringRes.general_cancel),
            initialMinutes = customMinutes,
            onConfirm = { minutes ->
                askingMinutes = false
                onCustom(minutes)
            },
            onDismiss = { askingMinutes = false },
        )
    }
}

/** The fade-out switch of the app's one sleep timer; absent in previews and screenshot tests, which then show no switch. */
@Composable
internal fun SleepFadeOutRow() {
    val timer = remember { KoinPlatform.getKoinOrNull()?.getOrNull<SleepTimer>() }
    if (timer != null) {
        val fade by timer.fadeOut.collectAsState()
        EmberSwitchRow(
            title = stringResource(StringRes.sleep_timer_fade_out),
            subtitle = stringResource(StringRes.sleep_timer_fade_out_sub),
            checked = fade,
            onCheckedChange = timer::setFadeOut,
        )
    }
}
