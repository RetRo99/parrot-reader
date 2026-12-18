package com.retro99.settings.ui

import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.heading
import resources.translations.reader_more_text_options
import resources.translations.reader_more_text_options_sub
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.IntentDispatcher
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.expandedState
import com.retro99.reader.domain.tts.ChapterAudioQueueCounts
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.reader.domain.model.ChapterProgressDisplayMode
import com.retro99.reader.domain.model.HighlightStyle
import com.retro99.reader.domain.model.NavigationAction
import com.retro99.reader.domain.model.ProgressBarPosition
import com.retro99.reader.domain.model.ProgressIndicatorMode
import com.retro99.settings.ui.model.FontFamilyUiModel
import com.retro99.settings.ui.model.ReaderTextAlignUiModel
import com.retro99.settings.ui.model.ReaderThemeUiModel
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_alignment
import resources.translations.reader_audio_progress_bar
import resources.translations.reader_boldness
import resources.translations.reader_double_tap_speed
import resources.translations.reader_eink_underline_hint
import resources.translations.reader_font
import resources.translations.reader_full_screen
import resources.translations.reader_full_screen_sub
import resources.translations.reader_hide_search_ahead
import resources.translations.reader_hide_search_ahead_sub
import resources.translations.reader_previously_after
import resources.translations.reader_previously_setting
import resources.translations.reader_previously_setting_sub
import resources.translations.reader_keep_formatting
import resources.translations.reader_keep_formatting_sub
import resources.translations.reader_keep_screen_on
import resources.translations.reader_keep_screen_on_sub
import resources.translations.reader_line_spacing
import resources.translations.reader_location
import resources.translations.reader_mode_pages
import resources.translations.reader_never
import resources.translations.reader_on_tap
import resources.translations.reader_page_color
import resources.translations.reader_page_turns
import resources.translations.reader_page_turns_auto_note
import resources.translations.reader_page_turns_pages_note
import resources.translations.reader_page_turns_scroll_note
import resources.translations.reader_pages_on_screen
import resources.translations.reader_pages_on_screen_auto_note
import resources.translations.reader_pages_on_screen_one
import resources.translations.reader_pages_on_screen_one_note
import resources.translations.reader_pages_on_screen_two
import resources.translations.reader_pages_on_screen_two_note
import resources.translations.reader_paragraph_spacing
import resources.translations.reader_position
import resources.translations.reader_progress_line
import resources.translations.reader_progress_line_nothing
import resources.translations.reader_read_aloud_note
import resources.translations.reader_book_pages
import resources.translations.reader_book_pages_sub
import resources.translations.reader_show_book_progress
import resources.translations.reader_show_book_progress_sub
import resources.translations.reader_show_time
import resources.translations.reader_show_time_left
import resources.translations.reader_show_time_sub
import resources.translations.reader_side_margins
import resources.translations.reader_simplify_styles
import resources.translations.reader_simplify_styles_sub
import resources.translations.reader_style_both
import resources.translations.reader_swap_direction
import resources.translations.reader_swap_sides
import resources.translations.reader_tap_left
import resources.translations.reader_tap_middle
import resources.translations.reader_tap_right
import resources.translations.reader_tap_to_turn
import resources.translations.reader_tap_to_turn_sub
import resources.translations.reader_text_size
import resources.translations.reader_tts
import resources.translations.general_cancel
import resources.translations.reader_tts_prepared_audio
import resources.translations.settings_chapter_audio_queue
import resources.translations.reader_tts_prepared_audio_delete_all
import resources.translations.reader_tts_prepared_audio_delete_all_confirm
import resources.translations.reader_tts_prepared_audio_delete_all_message
import resources.translations.reader_tts_prepared_audio_delete_all_title
import resources.translations.reader_tts_prepared_audio_empty
import resources.translations.reader_tts_prepared_audio_total_ios
import resources.translations.reader_tts_prepared_audio_of_limit
import resources.translations.reader_tts_prepared_audio_manual
import resources.translations.reader_tts_prepared_audio_automatic
import resources.translations.reader_tts_prepared_audio_note
import resources.translations.reader_tts_prepared_audio_note_sync_only
import resources.translations.reader_tts_prepared_audio_delete_all_message_sync_only
import resources.translations.reader_tts_chapter_audio_section
import resources.translations.reader_tts_storage
import resources.translations.reader_tts_sub
import resources.translations.reader_vertical_margins
import resources.translations.reader_volume_mapping
import resources.translations.reader_volume_turn
import resources.translations.reader_volume_turn_sub
import resources.translations.reader_zone_menu
import resources.translations.reader_zone_next
import resources.translations.reader_zone_previous
import resources.translations.settings_chapter_progress
import resources.translations.settings_chapter_progress_none
import resources.translations.settings_chapter_progress_percentage
import resources.translations.settings_chapter_progress_relative
import resources.translations.settings_highlight_color
import resources.translations.settings_highlight_style
import resources.translations.settings_highlight_style_highlight
import resources.translations.settings_highlight_style_underline
import resources.translations.settings_progress_bar
import resources.translations.settings_progress_bar_always
import resources.translations.settings_progress_bar_position_bottom
import resources.translations.settings_progress_bar_position_top
import resources.translations.settings_progress_indicator_book
import resources.translations.settings_progress_indicator_chapter
import resources.translations.settings_scroll_mode_auto
import resources.translations.settings_scroll_mode_scroll
import resources.translations.settings_show_reading_time
import resources.translations.settings_show_reading_time_description
import resources.translations.settings_text_align_center
import resources.translations.settings_text_align_end
import resources.translations.settings_text_align_justify
import resources.translations.settings_text_align_start
import resources.translations.settings_tts_enabled
import resources.translations.reader_tts_save_audio_while_listening
import resources.translations.reader_tts_save_audio_while_listening_sub
import resources.translations.reader_tts_prepare_upcoming_while_charging
import resources.translations.reader_tts_prepare_upcoming_while_charging_sub
import resources.translations.reader_tts_prepare_upcoming_while_charging_sub_ios
import resources.translations.reader_tts_auto_never
import resources.translations.reader_contents_chapter_quantity
import resources.translations.reader_previously_days
import resources.translations.reader_tts_auto_last_night
import resources.translations.reader_tts_auto_last_run
import resources.translations.reader_tts_auto_several_books
import resources.translations.settings_underline_color
import kotlin.math.roundToInt
import resources.translations.settings_update_linked_copies
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.offersPagesOnScreen
import com.retro99.base.ui.compose.windowSize

// The tabs' side inset: 24 from the screen edge on their own page; 16 inside a card (wide
// web's sections), Ember's inset inside cards (design/ember/DESIGN_SYSTEM.md).
internal val LocalTabPadding = staticCompositionLocalOf { 24.dp }

/** Tab content shown inside an Ember card: its groups sit 16dp in from the card edge. */
@Composable
internal fun InCardTabContent(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTabPadding provides 16.dp, content = content)
}

private const val MIN_FONT_SIZE = 0.5f
private const val MAX_FONT_SIZE = 3.0f
private const val FONT_SIZE_STEP = 0.05f
private const val MIN_FONT_WEIGHT = 0.5f
private const val MAX_FONT_WEIGHT = 2.0f
private const val FONT_WEIGHT_STEP = 0.1f
private const val MIN_LINE_HEIGHT = 1.0f
private const val MAX_LINE_HEIGHT = 2.5f
private const val LINE_HEIGHT_STEP = 0.1f
private const val MIN_PARAGRAPH_SPACING = 0.0
private const val MAX_PARAGRAPH_SPACING = 2.0
private const val PARAGRAPH_SPACING_STEP = 0.05
private const val MIN_HORIZONTAL_MARGIN = 0
private const val MAX_HORIZONTAL_MARGIN = 48
private const val MIN_VERTICAL_MARGIN = 0
private const val MAX_VERTICAL_MARGIN = 64
private const val MARGIN_STEP = 4
private const val MIN_DOUBLE_TAP_TIMEOUT = 200
private const val MAX_DOUBLE_TAP_TIMEOUT = 800
private const val DOUBLE_TAP_TIMEOUT_STEP = 50

/** Preset highlight colors for quick selection (ARGB). */
private val PresetHighlightColors = listOf(
    0x80FFEB3B.toInt(), // Yellow
    0x8081C784.toInt(), // Green
    0x8064B5F6.toInt(), // Blue
    0x80F48FB1.toInt(), // Pink
    0x80FFB74D.toInt(), // Orange
)

/** Grays used instead of the colors on e-ink screens. */
private val EinkHighlightColors = listOf(
    0xFFE0E0E0.toInt(),
    0xFFC0C0C0.toInt(),
    0xFFA0A0A0.toInt(),
    0xFF707070.toInt(),
    0xFF404040.toInt(),
)

private fun Float.roundToSingleDecimal(): Float = (this * 10).roundToInt() / 10f

private fun Double.roundToTwoDecimals(): Double = (this * 100).roundToInt() / 100.0

@Composable
private fun TabColumn(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        content()
    }
}

@Composable
private fun Padded(content: @Composable () -> Unit) {
    Column(modifier = Modifier.padding(horizontal = LocalTabPadding.current)) { content() }
}

/** Switch rows already have 16dp inner padding, so they get the rest of the tab's inset. */
@Composable
private fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    EmberSwitchRow(
        title = title,
        subtitle = subtitle,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = Modifier.padding(horizontal = LocalTabPadding.current - 16.dp),
    )
}


/**
 * The chapter-audio queue: how much it holds, and the one way into its sheet from outside
 * the reader. The sheet itself belongs to the reader, so pressing this asks for it rather
 * than navigating anywhere (see `ChapterAudioQueueStatus`).
 */
@Composable
private fun ChapterAudioQueueRow(counts: ChapterAudioQueueCounts, onOpen: () -> Unit) {
    val content = chapterAudioQueueRowContent(counts)
    val title = stringResource(StringRes.settings_chapter_audio_queue)
    val sub = stringResource(content.sub, *content.subArgs.toTypedArray())
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = "$title. $sub" }
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = Ember.colors.ink)
            Text(text = sub, style = Ember.type.meta, color = Ember.colors.ink2)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = Ember.colors.ink2)
    }
}

/** The charging switch's status line, under its description inside the card. */
@Composable
private fun AutomaticPreparationStatus(viewState: SettingsViewState) {
    val status = viewState.automaticPreparationStatus
    val statusLine = automaticPreparationStatusLine(
        status = status,
        lastRunWhen = status?.lastRunWhen.orEmpty(),
    )
    val statusArgs = if (statusLine.args.size == 2 && statusLine.args[1] == null) {
        statusLine.args.dropLast(1) + stringResource(StringRes.reader_tts_auto_several_books)
    } else {
        statusLine.args
    }
    val statusWords = statusArgs.filterNotNull().map { arg ->
        when (arg) {
            is AutomaticPreparationChapterCount ->
                pluralStringResource(PluralRes.reader_contents_chapter_quantity, arg.count, arg.count)
            is StringResource -> stringResource(arg)
            else -> arg
        }
    }
    Text(
        text = stringResource(statusLine.resource, *statusWords.toTypedArray()),
        style = Ember.type.meta.copy(fontWeight = FontWeight.Bold),
        color = Ember.colors.success,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
    )
}

/**
 * A card of the `prep-settings` board. These settings sit on a sheet that is already the
 * `surface` colour, so the card takes the page colour to stand apart from it; E-ink outlines it.
 */
@Composable
private fun ReadAloudCard(contentPadding: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clipFill(Ember.colors.bg, shape)
            .then(if (Ember.style.isEink) Modifier.border(2.dp, Ember.colors.line, shape) else Modifier)
            .padding(contentPadding),
        content = content,
    )
}

@Composable
private fun CardDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ember.colors.line))
}

/** Prepared chapter audio: how much there is, and one way to remove all of it. */
@Composable
private fun PreparedAudioRow(manualBytes: Long, automaticBytes: Long, deviceName: String?, onDeleteAll: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    val content = preparedAudioRowContent(manualBytes, automaticBytes)
    val manualLegend = stringResource(StringRes.reader_tts_prepared_audio_manual, content.manual)
    val automaticLegend = stringResource(StringRes.reader_tts_prepared_audio_automatic, content.automatic, content.automaticLimit)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(StringRes.reader_tts_prepared_audio), style = Ember.type.cardTitle, color = Ember.colors.ink, modifier = Modifier.weight(1f))
            Text(stringResource(StringRes.reader_tts_prepared_audio_of_limit, content.total, content.limit), style = Ember.type.meta, color = Ember.colors.ink2)
        }
        // D2's iPhone storage line: where the audio lives and that iCloud backup skips it.
        deviceName?.let { device ->
            Text(stringResource(StringRes.reader_tts_prepared_audio_total_ios, content.total, device), style = Ember.type.meta, color = Ember.colors.ink2)
        }
        PreparedAudioStorageBar(content, "$manualLegend. $automaticLegend")
        PreparedAudioLegend(manualLegend) { modifier -> Box(modifier.background(Ember.colors.accent)) }
        PreparedAudioLegend(automaticLegend) { modifier -> AutomaticAudioFill(modifier) }
        Text(stringResource(if (LocalCloudBookStorageEnabled.current) StringRes.reader_tts_prepared_audio_note else StringRes.reader_tts_prepared_audio_note_sync_only), style = Ember.type.meta, color = Ember.colors.ink2, modifier = Modifier.padding(top = 8.dp))
        if (content.canDeleteAll) {
            // Pulled back by its own 8 dp padding, so the text starts on the card's content line.
            Box(
                Modifier.offset(x = (-8).dp).heightIn(min = 48.dp).clip(CircleShape)
                    .clickable(role = Role.Button) { confirming = true }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(StringRes.reader_tts_prepared_audio_delete_all), style = Ember.type.meta, color = Ember.colors.destructive)
            }
        }
    }
    if (confirming) {
        EmberDialog(
            onDismissRequest = { confirming = false },
            title = stringResource(StringRes.reader_tts_prepared_audio_delete_all_title),
            actions = listOf(
                EmberDialogAction(
                    label = stringResource(StringRes.reader_tts_prepared_audio_delete_all_confirm),
                    style = EmberDialogActionStyle.Destructive,
                    onClick = { confirming = false; onDeleteAll() },
                ),
                EmberDialogAction(
                    label = stringResource(StringRes.general_cancel),
                    style = EmberDialogActionStyle.Neutral,
                    onClick = { confirming = false },
                ),
            ),
            content = {
                Text(
                    stringResource(
                        if (LocalCloudBookStorageEnabled.current) {
                            StringRes.reader_tts_prepared_audio_delete_all_message
                        } else {
                            StringRes.reader_tts_prepared_audio_delete_all_message_sync_only
                        },
                        content.total,
                    ),
                    style = Ember.type.meta,
                    color = Ember.colors.ink2,
                )
            },
        )
    }
}

@Composable
private fun PreparedAudioStorageBar(content: PreparedAudioRowContent, description: String) {
    val total = (content.manualFraction + content.automaticFraction).coerceAtMost(1f)
    val manual = content.manualFraction.coerceAtMost(total)
    val automatic = (total - manual).coerceAtLeast(0f)
    Row(
        Modifier.fillMaxWidth().height(14.dp).padding(vertical = 3.dp).clip(CircleShape)
            .semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        if (manual > 0f) Box(Modifier.weight(manual).fillMaxHeight().background(Ember.colors.accent))
        if (automatic > 0f) AutomaticAudioFill(Modifier.weight(automatic).fillMaxHeight())
        if (total < 1f) Box(Modifier.weight(1f - total).fillMaxHeight().background(Ember.colors.ink.copy(alpha = 0.12f)))
    }
}

/** The "prepared automatically" fill, for the bar and its legend swatch: lighter, dotted on e-ink. */
@Composable
private fun AutomaticAudioFill(modifier: Modifier) {
    if (Ember.style.isEink) {
        Canvas(modifier) {
            drawRect(Color.White)
            val gap = 5.dp.toPx()
            var x = 0f
            while (x < size.width) {
                drawLine(Color.Black, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                x += gap
            }
        }
    } else Box(modifier.background(Ember.colors.accent.copy(alpha = 0.35f)))
}

/** One legend line with the swatch of its part of the bar, as the `prep-settings` board draws it. */
@Composable
private fun PreparedAudioLegend(text: String, swatch: @Composable (Modifier) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        swatch(
            Modifier.size(10.dp).clip(RoundedCornerShape(3.dp))
                .then(if (Ember.style.isEink) Modifier.border(1.dp, Color.Black, RoundedCornerShape(3.dp)) else Modifier),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = Ember.type.meta, color = Ember.colors.ink2)
    }
}

// ---------------------------------------------------------------------------------------------
// Text
// ---------------------------------------------------------------------------------------------

@Composable
internal fun TextTab(
    viewState: SettingsViewState,
    intentDispatcher: IntentDispatcher<SettingsIntent>,
    onAddFont: () -> Unit,
) {
    // Colour, size and font first; the rarer options sit behind one row.
    var showMore by remember { mutableStateOf(false) }
    val isEink = Ember.style.isEink
    val enabledThemes = if (isEink) setOf(ReaderThemeUiModel.LIGHT) else ReaderThemeUiModel.entries.toSet()

    TabColumn {
        Padded {
            ReaderSectionLabel(stringResource(StringRes.reader_page_color))
            PageColorTiles(
                selected = viewState.theme,
                enabledThemes = enabledThemes,
                onSelected = { intentDispatcher(SettingsIntent.OnThemeChanged(it)) },
            )
        }

        Padded {
            StepperRow(
                title = stringResource(StringRes.reader_text_size),
                value = "${(viewState.fontSize * 100).roundToInt()}%",
                hint = textSizeHint(viewState.fontSize),
                onDecrease = {
                    val value = (viewState.fontSize.toFloat() - FONT_SIZE_STEP).coerceAtLeast(MIN_FONT_SIZE)
                    intentDispatcher(SettingsIntent.OnFontSizeChanged(value.toDouble().roundToTwoDecimals()))
                },
                onIncrease = {
                    val value = (viewState.fontSize.toFloat() + FONT_SIZE_STEP).coerceAtMost(MAX_FONT_SIZE)
                    intentDispatcher(SettingsIntent.OnFontSizeChanged(value.toDouble().roundToTwoDecimals()))
                },
                decreaseContent = { StepperLetter(14) },
                increaseContent = { StepperLetter(22) },
            )
        }

        Column {
            Padded { ReaderSectionLabel(stringResource(StringRes.reader_font)) }
            FontChips(
                fonts = FontFamilyUiModel.BUILT_IN + viewState.customFonts,
                selected = viewState.fontFamily,
                onSelected = { intentDispatcher(SettingsIntent.OnFontFamilyChanged(it)) },
                onAddFont = onAddFont,
                onRemove = { intentDispatcher(SettingsIntent.OnCustomFontRemoved(it)) },
            )
        }

        MoreRow(
            title = stringResource(StringRes.reader_more_text_options),
            subtitle = stringResource(StringRes.reader_more_text_options_sub),
            expanded = showMore,
            onClick = { showMore = !showMore },
        )
        if (showMore) TextMoreOptions(viewState, intentDispatcher)
    }
}

/** Bold, formatting, spacing, alignment and simplified styles: the options behind "More text options". */
@Composable
private fun TextMoreOptions(
    viewState: SettingsViewState,
    intentDispatcher: IntentDispatcher<SettingsIntent>,
) {
    TabColumn {
        Padded {
            StepperRow(
                title = stringResource(StringRes.reader_boldness),
                value = "${(viewState.fontWeight * 100).roundToInt()}%",
                hint = boldnessHint(viewState.fontWeight),
                onDecrease = {
                    val value = (viewState.fontWeight.toFloat() - FONT_WEIGHT_STEP).coerceAtLeast(MIN_FONT_WEIGHT)
                    intentDispatcher(SettingsIntent.OnFontWeightChanged(value.toDouble().roundToTwoDecimals()))
                },
                onIncrease = {
                    val value = (viewState.fontWeight.toFloat() + FONT_WEIGHT_STEP).coerceAtMost(MAX_FONT_WEIGHT)
                    intentDispatcher(SettingsIntent.OnFontWeightChanged(value.toDouble().roundToTwoDecimals()))
                },
            )
        }

        SwitchRow(
            title = stringResource(StringRes.reader_keep_formatting),
            subtitle = stringResource(StringRes.reader_keep_formatting_sub),
            checked = viewState.publisherStyles,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnPublisherStylesChanged(it)) },
        )

        if (!viewState.publisherStyles) {
            Padded {
                StepperRow(
                    title = stringResource(StringRes.reader_line_spacing),
                    value = viewState.lineHeight.toString(),
                    hint = lineSpacingHint(viewState.lineHeight),
                    onDecrease = {
                        val value = (viewState.lineHeight - LINE_HEIGHT_STEP).coerceAtLeast(MIN_LINE_HEIGHT)
                        intentDispatcher(SettingsIntent.OnLineHeightChanged(value.roundToSingleDecimal()))
                    },
                    onIncrease = {
                        val value = (viewState.lineHeight + LINE_HEIGHT_STEP).coerceAtMost(MAX_LINE_HEIGHT)
                        intentDispatcher(SettingsIntent.OnLineHeightChanged(value.roundToSingleDecimal()))
                    },
                )
            }
            Padded {
                StepperRow(
                    title = stringResource(StringRes.reader_paragraph_spacing),
                    value = "${(viewState.paragraphSpacing * 100).roundToInt()}%",
                    hint = paragraphSpacingHint(viewState.paragraphSpacing),
                    onDecrease = {
                        val value = (viewState.paragraphSpacing - PARAGRAPH_SPACING_STEP)
                            .coerceAtLeast(MIN_PARAGRAPH_SPACING)
                        intentDispatcher(SettingsIntent.OnParagraphSpacingChanged(value.roundToTwoDecimals()))
                    },
                    onIncrease = {
                        val value = (viewState.paragraphSpacing + PARAGRAPH_SPACING_STEP)
                            .coerceAtMost(MAX_PARAGRAPH_SPACING)
                        intentDispatcher(SettingsIntent.OnParagraphSpacingChanged(value.roundToTwoDecimals()))
                    },
                )
            }
            Padded {
                ReaderSectionLabel(stringResource(StringRes.reader_alignment))
                SegmentedPill(
                    options = ReaderTextAlignUiModel.entries,
                    selected = viewState.textAlign,
                    label = { align -> alignLabel(align) },
                    onSelected = { intentDispatcher(SettingsIntent.OnTextAlignChanged(it)) },
                )
            }
        }

        SwitchRow(
            title = stringResource(StringRes.reader_simplify_styles),
            subtitle = stringResource(StringRes.reader_simplify_styles_sub),
            checked = viewState.textNormalization,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnTextNormalizationChanged(it)) },
        )
    }
}

/** A row that opens or closes a group of rarer options, with the same title and subtitle look as a setting. */
@Composable
internal fun MoreRow(title: String, subtitle: String, expanded: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) {}
            .expandedState(expanded)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = LocalTabPadding.current),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = Ember.colors.ink)
            Text(text = subtitle, style = Ember.type.meta, color = Ember.colors.ink2)
        }
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = Ember.colors.ink2,
            modifier = Modifier.rotate(if (expanded) 90f else 0f),
        )
    }
}

/** A heading between the groups that share the Page tab. */
@Composable
internal fun TabSectionHeading(text: String) {
    Text(
        text = text,
        style = Ember.type.section,
        color = Ember.colors.ink,
        modifier = Modifier.padding(start = LocalTabPadding.current, top = 8.dp).semantics { heading() },
    )
}

/** Dictionary, look up and translation: what Parrot does with a word you select. */
@Composable
internal fun WordsTab() {
    TabColumn {
        Padded {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                com.retro99.saved.ui.selection.SelectionMenuSettingsRow()
                com.retro99.saved.ui.dictionary.DictionaryPackCard()
                com.retro99.saved.ui.dictionary.LookupSettingsCard()
                com.retro99.saved.ui.dictionary.TranslationLanguagesCard()
            }
        }
    }
}

@Composable
private fun alignLabel(align: ReaderTextAlignUiModel): String = stringResource(
    when (align) {
        ReaderTextAlignUiModel.START -> StringRes.settings_text_align_start
        ReaderTextAlignUiModel.END -> StringRes.settings_text_align_end
        ReaderTextAlignUiModel.CENTER -> StringRes.settings_text_align_center
        ReaderTextAlignUiModel.JUSTIFY -> StringRes.settings_text_align_justify
    },
)

// ---------------------------------------------------------------------------------------------
// Page
// ---------------------------------------------------------------------------------------------

@Composable
internal fun PageTab(
    viewState: SettingsViewState,
    intentDispatcher: IntentDispatcher<SettingsIntent>,
) {
    TabColumn {
        Padded {
            ReaderSectionLabel(stringResource(StringRes.reader_page_turns))
            SegmentedPill(
                options = listOf<Boolean?>(null, false, true),
                selected = viewState.scrollMode,
                label = { mode -> scrollModeLabel(mode) },
                onSelected = { intentDispatcher(SettingsIntent.OnScrollModeChanged(it)) },
            )
            Text(
                text = stringResource(
                    when (viewState.scrollMode) {
                        null -> StringRes.reader_page_turns_auto_note
                        false -> StringRes.reader_page_turns_pages_note
                        true -> StringRes.reader_page_turns_scroll_note
                    },
                ),
                style = Ember.type.meta,
                color = Ember.colors.ink2,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        // The web always offers it (reader-glue.mjs fitSpread); a phone or tablet from the web's
        // two-page width (offersPagesOnScreen). A scrolled book has no pages to put side by side.
        if ((isWebPlatform() || offersPagesOnScreen(windowSize())) && viewState.scrollMode != true) Padded {
            ReaderSectionLabel(stringResource(StringRes.reader_pages_on_screen))
            SegmentedPill(
                options = listOf<Int?>(null, 1, 2),
                selected = viewState.pagesPerScreen,
                label = { pages -> pagesOnScreenLabel(pages) },
                onSelected = { intentDispatcher(SettingsIntent.OnPagesPerScreenChanged(it)) },
            )
            Text(
                text = stringResource(
                    when (viewState.pagesPerScreen) {
                        1 -> StringRes.reader_pages_on_screen_one_note
                        2 -> StringRes.reader_pages_on_screen_two_note
                        else -> StringRes.reader_pages_on_screen_auto_note
                    },
                ),
                style = Ember.type.meta,
                color = Ember.colors.ink2,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Padded {
            StepperRow(
                title = stringResource(StringRes.reader_side_margins),
                value = viewState.marginHorizontal.toString(),
                hint = marginHint(viewState.marginHorizontal),
                onDecrease = {
                    val value = (viewState.marginHorizontal - MARGIN_STEP).coerceAtLeast(MIN_HORIZONTAL_MARGIN)
                    intentDispatcher(SettingsIntent.OnMarginHorizontalChanged(value))
                },
                onIncrease = {
                    val value = (viewState.marginHorizontal + MARGIN_STEP).coerceAtMost(MAX_HORIZONTAL_MARGIN)
                    intentDispatcher(SettingsIntent.OnMarginHorizontalChanged(value))
                },
            )
        }

        Padded {
            StepperRow(
                title = stringResource(StringRes.reader_vertical_margins),
                value = viewState.marginVertical.toString(),
                hint = marginHint(viewState.marginVertical),
                onDecrease = {
                    val value = (viewState.marginVertical - MARGIN_STEP).coerceAtLeast(MIN_VERTICAL_MARGIN)
                    intentDispatcher(SettingsIntent.OnMarginVerticalChanged(value))
                },
                onIncrease = {
                    val value = (viewState.marginVertical + MARGIN_STEP).coerceAtMost(MAX_VERTICAL_MARGIN)
                    intentDispatcher(SettingsIntent.OnMarginVerticalChanged(value))
                },
            )
        }

        // A browser tab has no status bar to hide (HideSystemBars.wasmJs.kt), so the web leaves this out.
        if (!isWebPlatform()) SwitchRow(
            title = stringResource(StringRes.reader_full_screen),
            subtitle = stringResource(StringRes.reader_full_screen_sub),
            checked = viewState.fullscreenMode,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnFullscreenModeChanged(it)) },
        )
    }
}

@Composable
private fun scrollModeLabel(mode: Boolean?): String = stringResource(
    when (mode) {
        null -> StringRes.settings_scroll_mode_auto
        false -> StringRes.reader_mode_pages
        true -> StringRes.settings_scroll_mode_scroll
    },
)

@Composable
private fun pagesOnScreenLabel(pages: Int?): String = stringResource(
    when (pages) {
        1 -> StringRes.reader_pages_on_screen_one
        2 -> StringRes.reader_pages_on_screen_two
        else -> StringRes.settings_scroll_mode_auto
    },
)

// ---------------------------------------------------------------------------------------------
// Progress
// ---------------------------------------------------------------------------------------------

@Composable
internal fun ProgressTab(
    viewState: SettingsViewState,
    intentDispatcher: IntentDispatcher<SettingsIntent>,
) {
    TabColumn {
        Padded {
            ReaderSectionLabel(stringResource(StringRes.settings_progress_bar))
            SegmentedPill(
                options = listOf<Boolean?>(true, null, false),
                selected = viewState.showProgressBar,
                label = { mode ->
                    stringResource(
                        when (mode) {
                            true -> StringRes.settings_progress_bar_always
                            null -> StringRes.reader_on_tap
                            false -> StringRes.reader_never
                        },
                    )
                },
                onSelected = { intentDispatcher(SettingsIntent.OnShowProgressBarChanged(it)) },
            )
        }

        Padded {
            ReaderSectionLabel(stringResource(StringRes.reader_position))
            SegmentedPill(
                options = ProgressBarPosition.entries,
                selected = viewState.progressBarPosition,
                label = { position ->
                    stringResource(
                        when (position) {
                            ProgressBarPosition.TOP -> StringRes.settings_progress_bar_position_top
                            ProgressBarPosition.BOTTOM -> StringRes.settings_progress_bar_position_bottom
                        },
                    )
                },
                onSelected = { intentDispatcher(SettingsIntent.OnProgressBarPositionChanged(it)) },
            )
        }

        Padded {
            ReaderSectionLabel(stringResource(StringRes.settings_chapter_progress))
            SegmentedPill(
                options = ChapterProgressDisplayMode.entries,
                selected = viewState.chapterProgressDisplayMode,
                label = { mode ->
                    stringResource(
                        when (mode) {
                            ChapterProgressDisplayMode.NONE -> StringRes.settings_chapter_progress_none
                            ChapterProgressDisplayMode.PERCENTAGE -> StringRes.settings_chapter_progress_percentage
                            ChapterProgressDisplayMode.RELATIVE -> StringRes.settings_chapter_progress_relative
                            ChapterProgressDisplayMode.FIXED -> StringRes.reader_location
                        },
                    )
                },
                onSelected = { intentDispatcher(SettingsIntent.OnChapterProgressDisplayModeChanged(it)) },
            )
        }

        Padded {
            ReaderSectionLabel(stringResource(StringRes.reader_progress_line))
            SegmentedPill(
                options = ProgressIndicatorMode.entries,
                selected = viewState.progressIndicatorMode,
                label = { mode ->
                    stringResource(
                        when (mode) {
                            ProgressIndicatorMode.NONE -> StringRes.reader_progress_line_nothing
                            ProgressIndicatorMode.CHAPTER -> StringRes.settings_progress_indicator_chapter
                            ProgressIndicatorMode.BOOK -> StringRes.settings_progress_indicator_book
                        },
                    )
                },
                onSelected = { intentDispatcher(SettingsIntent.OnProgressIndicatorModeChanged(it)) },
            )
        }

        SwitchRow(
            title = stringResource(StringRes.reader_book_pages),
            subtitle = stringResource(StringRes.reader_book_pages_sub),
            checked = viewState.showBookPages,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnShowBookPagesChanged(it)) },
            enabled = viewState.chapterProgressDisplayMode == ChapterProgressDisplayMode.RELATIVE,
        )
        SwitchRow(
            title = stringResource(StringRes.reader_show_book_progress),
            subtitle = stringResource(StringRes.reader_show_book_progress_sub),
            checked = viewState.showTotalProgress,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnShowTotalProgressChanged(it)) },
        )
        SwitchRow(
            title = stringResource(StringRes.reader_show_time),
            subtitle = stringResource(StringRes.reader_show_time_sub),
            checked = viewState.showCurrentTime,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnShowCurrentTimeChanged(it)) },
        )
        SwitchRow(
            title = stringResource(StringRes.reader_show_time_left),
            subtitle = stringResource(StringRes.settings_show_reading_time_description),
            checked = viewState.showReadingTime,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnShowReadingTimeChanged(it)) },
        )
        SwitchRow(
            title = stringResource(StringRes.settings_update_linked_copies),
            subtitle = null,
            checked = viewState.updateLinkedCopies,
            onCheckedChange = { enabled ->
                intentDispatcher(SettingsIntent.OnUpdateLinkedCopiesChanged(enabled))
            },
        )
        SwitchRow(
            title = stringResource(StringRes.reader_hide_search_ahead),
            subtitle = stringResource(StringRes.reader_hide_search_ahead_sub),
            checked = viewState.hideSearchResultsAhead,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnHideSearchAheadChanged(it)) },
        )
        SwitchRow(
            title = stringResource(StringRes.reader_previously_setting),
            subtitle = stringResource(StringRes.reader_previously_setting_sub),
            checked = viewState.previouslyDays > 0,
            onCheckedChange = { on ->
                intentDispatcher(SettingsIntent.OnPreviouslyDaysChanged(if (on) 7 else 0))
            },
        )
        if (viewState.previouslyDays > 0) {
            Padded {
                StepperRow(
                    title = stringResource(StringRes.reader_previously_after),
                    value = pluralStringResource(PluralRes.reader_previously_days, viewState.previouslyDays, viewState.previouslyDays),
                    hint = null,
                    onDecrease = {
                        intentDispatcher(SettingsIntent.OnPreviouslyDaysChanged((viewState.previouslyDays - 1).coerceAtLeast(1)))
                    },
                    onIncrease = {
                        intentDispatcher(SettingsIntent.OnPreviouslyDaysChanged((viewState.previouslyDays + 1).coerceAtMost(90)))
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Controls
// ---------------------------------------------------------------------------------------------

@Composable
internal fun ControlsTab(
    viewState: SettingsViewState,
    intentDispatcher: IntentDispatcher<SettingsIntent>,
) {
    TabColumn {
        SwitchRow(
            title = stringResource(StringRes.reader_tap_to_turn),
            subtitle = stringResource(StringRes.reader_tap_to_turn_sub),
            checked = viewState.tapNavigationEnabled,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnTapNavigationEnabledChanged(it)) },
        )

        Padded {
            TapZoneDiagram(
                enabled = viewState.tapNavigationEnabled,
                leftAction = viewState.leftTapAction,
                rightAction = viewState.rightTapAction,
            )
            SwapPill(
                enabled = viewState.tapNavigationEnabled,
                onClick = {
                    intentDispatcher(SettingsIntent.OnLeftTapActionChanged(viewState.rightTapAction))
                    intentDispatcher(SettingsIntent.OnRightTapActionChanged(viewState.leftTapAction))
                },
                modifier = Modifier.padding(top = 14.dp),
            )
        }

        Padded {
            StepperRow(
                title = stringResource(StringRes.reader_double_tap_speed),
                value = "${viewState.doubleTapTimeoutMs} ms",
                hint = doubleTapHint(viewState.doubleTapTimeoutMs),
                onDecrease = {
                    val value = (viewState.doubleTapTimeoutMs - DOUBLE_TAP_TIMEOUT_STEP)
                        .coerceAtLeast(MIN_DOUBLE_TAP_TIMEOUT)
                    intentDispatcher(SettingsIntent.OnDoubleTapTimeoutChanged(value))
                },
                onIncrease = {
                    val value = (viewState.doubleTapTimeoutMs + DOUBLE_TAP_TIMEOUT_STEP)
                        .coerceAtMost(MAX_DOUBLE_TAP_TIMEOUT)
                    intentDispatcher(SettingsIntent.OnDoubleTapTimeoutChanged(value))
                },
            )
        }

        SwitchRow(
            title = stringResource(StringRes.reader_volume_turn),
            subtitle = stringResource(StringRes.reader_volume_turn_sub),
            checked = viewState.volumeButtonsEnabled,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnVolumeButtonsEnabledChanged(it)) },
        )

        if (viewState.volumeButtonsEnabled) {
            Padded {
                Text(
                    text = stringResource(
                        StringRes.reader_volume_mapping,
                        actionName(viewState.volumeUpAction),
                        actionName(viewState.volumeDownAction),
                    ),
                    style = Ember.type.meta,
                    color = Ember.colors.ink2,
                )
                SwapPill(
                    enabled = true,
                    label = stringResource(StringRes.reader_swap_direction),
                    onClick = {
                        intentDispatcher(SettingsIntent.OnVolumeUpActionChanged(viewState.volumeDownAction))
                        intentDispatcher(SettingsIntent.OnVolumeDownActionChanged(viewState.volumeUpAction))
                    },
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun actionName(action: NavigationAction): String = stringResource(
    when (action) {
        NavigationAction.NEXT_PAGE -> StringRes.reader_zone_next
        NavigationAction.PREVIOUS_PAGE -> StringRes.reader_zone_previous
    },
)

@Composable
private fun SwapPill(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(StringRes.reader_swap_sides),
) {
    val colors = Ember.colors
    val style = Ember.style

    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .border(style.border, colors.chipBorder, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.SwapHoriz,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = colors.accentText,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = Ember.type.label.copy(fontSize = 15.sp),
            color = colors.accentText,
        )
    }
}

/** A 150dp box split into left, middle and right tap zones, showing what each one does. */
@Composable
private fun TapZoneDiagram(
    enabled: Boolean,
    leftAction: NavigationAction,
    rightAction: NavigationAction,
) {
    val colors = Ember.colors
    val style = Ember.style
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clipFill(colors.surface, shape)
            .border(if (style.isEink) 2.dp else style.border, colors.chipBorder, shape),
    ) {
        // 150dp, or taller when large text needs it.
        Row(modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp).height(IntrinsicSize.Max)) {
            TapZone(
                modifier = Modifier
                    .weight(0.36f)
                    .fillMaxSize()
                    .background(if (style.isEink) Color.Transparent else colors.bg),
                action = leftAction,
                caption = stringResource(StringRes.reader_tap_left),
            )
            TapZone(
                modifier = Modifier.weight(0.28f).fillMaxSize(),
                action = null,
                caption = stringResource(StringRes.reader_tap_middle),
            )
            TapZone(
                modifier = Modifier
                    .weight(0.36f)
                    .fillMaxSize()
                    .background(if (style.isEink) Color.Transparent else colors.bg),
                action = rightAction,
                caption = stringResource(StringRes.reader_tap_right),
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .dashedDividerAt(0.36f, colors.chipBorder)
                .dashedDividerAt(0.64f, colors.chipBorder),
        )
    }
}

@Composable
private fun TapZone(
    modifier: Modifier,
    action: NavigationAction?,
    caption: String,
) {
    val colors = Ember.colors

    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when (action) {
            NavigationAction.PREVIOUS_PAGE -> Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = colors.ink,
            )

            NavigationAction.NEXT_PAGE -> Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = colors.ink,
            )

            null -> Unit
        }
        Text(
            text = if (action != null) actionName(action) else stringResource(StringRes.reader_zone_menu),
            style = Ember.type.meta.copy(
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            ),
            color = if (action != null) colors.ink else colors.ink2,
            textAlign = TextAlign.Center,
        )
        Text(
            text = caption,
            style = Ember.type.meta,
            color = colors.ink2,
            textAlign = TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Read aloud
// ---------------------------------------------------------------------------------------------

@Composable
internal fun ReadAloudTab(
    viewState: SettingsViewState,
    intentDispatcher: IntentDispatcher<SettingsIntent>,
) {
    val isEink = Ember.style.isEink
    val presets = if (isEink) EinkHighlightColors else PresetHighlightColors
    val style = viewState.highlightStyle
    val showsHighlight = style == HighlightStyle.HIGHLIGHT || style == HighlightStyle.HIGHLIGHT_UNDERLINE
    val showsUnderline = style == HighlightStyle.UNDERLINE || style == HighlightStyle.HIGHLIGHT_UNDERLINE

    TabColumn {
        if (isTtsSupported) {
            SwitchRow(
                title = stringResource(StringRes.reader_tts),
                subtitle = stringResource(StringRes.reader_tts_sub),
                checked = viewState.ttsEnabled,
                onCheckedChange = { intentDispatcher(SettingsIntent.OnTtsEnabledChanged(it)) },
            )
            // The designer's answer 7 and the prep-settings board: card 1 "Chapter audio",
            // card 2 "Storage", each under its own eyebrow.
            Padded { ReaderSectionLabel(stringResource(StringRes.reader_tts_chapter_audio_section)) }
            Padded {
                ReadAloudCard(contentPadding = 0.dp) {
                    EmberSwitchRow(
                        title = stringResource(StringRes.reader_tts_save_audio_while_listening),
                        subtitle = stringResource(StringRes.reader_tts_save_audio_while_listening_sub),
                        checked = viewState.saveAudioWhileListening,
                        onCheckedChange = { intentDispatcher(SettingsIntent.OnSaveAudioWhileListeningChanged(it)) },
                    )
                    CardDivider()
                    EmberSwitchRow(
                        title = stringResource(StringRes.reader_tts_prepare_upcoming_while_charging),
                        subtitle = viewState.chapterAudioDeviceName?.let { device ->
                            stringResource(StringRes.reader_tts_prepare_upcoming_while_charging_sub_ios, device)
                        } ?: stringResource(StringRes.reader_tts_prepare_upcoming_while_charging_sub),
                        checked = viewState.prepareUpcomingWhileCharging,
                        onCheckedChange = { intentDispatcher(SettingsIntent.OnPrepareUpcomingWhileChargingChanged(it)) },
                    )
                    AutomaticPreparationStatus(viewState)
                    CardDivider()
                    ChapterAudioQueueRow(
                        counts = viewState.chapterAudioQueueCounts,
                        onOpen = { intentDispatcher(SettingsIntent.OnOpenChapterAudioQueue) },
                    )
                }
            }
            Padded { ReaderSectionLabel(stringResource(StringRes.reader_tts_storage)) }
            Padded {
                ReadAloudCard {
                    PreparedAudioRow(
                        manualBytes = viewState.preparedAudioManualBytes,
                        automaticBytes = viewState.preparedAudioAutomaticBytes,
                        deviceName = viewState.chapterAudioDeviceName,
                        onDeleteAll = { intentDispatcher(SettingsIntent.OnDeleteAllPreparedAudio) },
                    )
                }
            }
        }
        SwitchRow(
            title = stringResource(StringRes.reader_keep_screen_on),
            subtitle = stringResource(StringRes.reader_keep_screen_on_sub),
            checked = viewState.keepScreenOnDuringAudio,
            onCheckedChange = { intentDispatcher(SettingsIntent.OnKeepScreenOnDuringAudioChanged(it)) },
        )

        Padded {
            ReaderSectionLabel(stringResource(StringRes.reader_audio_progress_bar))
            SegmentedPill(
                options = listOf<Boolean?>(null, false),
                selected = viewState.showAudioProgressBar,
                label = { mode ->
                    stringResource(if (mode == null) StringRes.reader_on_tap else StringRes.reader_never)
                },
                onSelected = { intentDispatcher(SettingsIntent.OnShowAudioProgressBarChanged(it)) },
            )
        }

        Padded {
            ReaderSectionLabel(stringResource(StringRes.settings_highlight_style))
            SegmentedPill(
                options = HighlightStyle.entries,
                selected = style,
                label = { option ->
                    stringResource(
                        when (option) {
                            HighlightStyle.HIGHLIGHT -> StringRes.settings_highlight_style_highlight
                            HighlightStyle.UNDERLINE -> StringRes.settings_highlight_style_underline
                            HighlightStyle.HIGHLIGHT_UNDERLINE -> StringRes.reader_style_both
                        },
                    )
                },
                onSelected = { intentDispatcher(SettingsIntent.OnHighlightStyleChanged(it)) },
            )
        }

        if (showsHighlight) {
            Padded {
                val title = stringResource(StringRes.settings_highlight_color)
                ReaderSectionLabel(title)
                HighlightColorSwatches(
                    title = title,
                    presets = presets,
                    selectedColor = viewState.highlightColor,
                    onColorSelected = { intentDispatcher(SettingsIntent.OnHighlightColorChanged(it)) },
                )
            }
        }
        if (showsUnderline) {
            Padded {
                val title = stringResource(StringRes.settings_underline_color)
                ReaderSectionLabel(title)
                HighlightColorSwatches(
                    title = title,
                    presets = presets,
                    selectedColor = viewState.underlineColor,
                    onColorSelected = { intentDispatcher(SettingsIntent.OnUnderlineColorChanged(it)) },
                )
            }
        }

        Padded {
            if (isEink) {
                Text(
                    text = stringResource(StringRes.reader_eink_underline_hint),
                    style = Ember.type.meta,
                    color = Ember.colors.ink2,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            Text(
                text = stringResource(StringRes.reader_read_aloud_note),
                style = Ember.type.meta,
                color = Ember.colors.ink2,
            )
        }
    }
}
