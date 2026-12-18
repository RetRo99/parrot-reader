package com.retro99.settings.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.skydoves.colorpicker.compose.HsvColorPicker
import com.github.skydoves.colorpicker.compose.rememberColorPickerController
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.rememberScreenReaderOn
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.Slider
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.settings.ui.model.FontFamilyUiModel
import com.retro99.settings.ui.model.ReaderThemeUiModel
import com.retro99.settings.ui.model.browserDrawnLabel
import com.retro99.settings.ui.model.toPreviewFontFamily
import com.retro99.settings.ui.model.toWeightedPreviewFontFamily
import com.retro99.reader.domain.model.HighlightStyle
import com.retro99.settings.ui.model.ReaderTextAlignUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import org.jetbrains.compose.resources.StringResource
import resources.translations.general_cancel
import resources.translations.general_ok
import resources.translations.settings_color_hue
import resources.translations.settings_color_hue_value
import resources.translations.settings_color_saturation
import resources.translations.settings_color_saturation_value
import resources.translations.settings_font_remove
import resources.translations.settings_font_remove_confirm
import resources.translations.settings_font_remove_message
import resources.translations.settings_font_remove_title
import resources.translations.reader_decrease
import resources.translations.reader_hint_bold
import resources.translations.reader_hint_default
import resources.translations.reader_hint_fast
import resources.translations.reader_hint_large
import resources.translations.reader_hint_light
import resources.translations.reader_hint_loose
import resources.translations.reader_hint_medium
import resources.translations.reader_hint_narrow
import resources.translations.reader_hint_none
import resources.translations.reader_hint_normal
import resources.translations.reader_hint_relaxed
import resources.translations.reader_hint_small
import resources.translations.reader_hint_tight
import resources.translations.reader_hint_wide
import resources.translations.reader_increase
import resources.translations.reader_value_with_hint
import resources.translations.settings_custom_color
import resources.translations.settings_font_family_accessible_dfa
import resources.translations.settings_font_family_add
import resources.translations.settings_font_family_cursive
import resources.translations.settings_font_family_fantasy
import resources.translations.settings_font_family_ia_writer_duospace
import resources.translations.settings_font_family_monospace
import resources.translations.settings_font_family_open_dyslexic
import resources.translations.settings_font_family_sans_serif
import resources.translations.settings_font_family_serif
import resources.translations.reader_font_book
import resources.translations.reader_theme_match_app
import resources.translations.settings_reader_preview_sample
import resources.translations.settings_color_yellow
import resources.translations.settings_color_green
import resources.translations.settings_color_blue
import resources.translations.settings_color_pink
import resources.translations.settings_color_orange
import resources.translations.settings_color_gray_lightest
import resources.translations.settings_color_gray_light
import resources.translations.settings_color_gray
import resources.translations.settings_color_gray_dark
import resources.translations.settings_color_gray_darkest
import resources.translations.settings_color_numbered
import kotlin.math.roundToInt
import resources.translations.settings_theme_dark
import resources.translations.settings_theme_light
import resources.translations.settings_theme_sepia
import com.retro99.base.ui.compose.clipFill

/** Tabs of the reader settings sheet. */
internal enum class ReaderSettingsTab {
    TEXT,
    PAGE,
    READ_ALOUD,
    WORDS,
}

/** Label above a group of controls, with the sheet's 24dp side padding. */
@Composable
internal fun ReaderSectionLabel(text: String, modifier: Modifier = Modifier) {
    EmberSectionLabel(text = text, modifier = modifier.padding(bottom = 8.dp))
}

/** Pill of equal segments; the selected one is filled. */
@Composable
internal fun <T> SegmentedPill(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clipFill(colors.bg, CircleShape)
            .border(style.border, colors.chipBorder, CircleShape)
            .padding(3.dp)
            .selectableGroup(),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clipFill(if (isSelected) colors.accent else Color.Transparent, CircleShape)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelected(option) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(option),
                    style = Ember.type.meta.copy(
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                    ),
                    color = if (isSelected) colors.onAccent else colors.ink2,
                    textAlign = TextAlign.Center, // wraps instead of clipping at large font sizes
                )
            }
        }
    }
}

/** Title with a value line on the left and two round − / + buttons on the right. */
@Composable
internal fun StepperRow(
    title: String,
    value: String,
    hint: String?,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier,
    decreaseContent: @Composable () -> Unit = { StepperIcon(isPlus = false) },
    increaseContent: @Composable () -> Unit = { StepperIcon(isPlus = true) },
) {
    val colors = Ember.colors

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                color = colors.ink,
            )
            Text(
                text = if (hint != null) {
                    stringResource(StringRes.reader_value_with_hint, value, hint)
                } else {
                    value
                },
                style = Ember.type.meta,
                color = colors.ink2,
                // Read out the new value after a − / + tap.
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        StepperButton(
            description = stringResource(StringRes.reader_decrease, title),
            onClick = onDecrease,
            content = decreaseContent,
        )
        Spacer(modifier = Modifier.width(12.dp))
        StepperButton(
            description = stringResource(StringRes.reader_increase, title),
            onClick = onIncrease,
            content = increaseContent,
        )
    }
}

@Composable
private fun StepperButton(
    description: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = Ember.colors
    val style = Ember.style

    Box(
        modifier = Modifier
            .size(48.dp)
            .clipFill(colors.chip, CircleShape)
            .border(style.border, colors.chipBorder, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
internal fun StepperIcon(isPlus: Boolean) {
    Icon(
        imageVector = if (isPlus) Icons.Outlined.Add else Icons.Outlined.Remove,
        contentDescription = null,
        modifier = Modifier.size(22.dp),
        tint = Ember.colors.ink,
    )
}

/** Serif "A" used on the text size buttons. */
@Composable
internal fun StepperLetter(fontSizeSp: Int) {
    Text(
        text = "A",
        // A glyph standing in for an icon: fixed size so it stays inside its 44dp button.
        style = with(LocalDensity.current) {
            Ember.type.cardTitle.copy(fontSize = fontSizeSp.dp.toSp(), lineHeight = (fontSizeSp + 4).dp.toSp())
        },
        color = Ember.colors.ink,
    )
}

/** Thin divider between groups inside a tab. */
@Composable
internal fun ReaderDivider() {
    HorizontalDivider(thickness = Ember.style.border, color = Ember.colors.line)
}

// ---- Plain-words hints for stepper values ----

@Composable
internal fun textSizeHint(fraction: Double): String = stringResource(textSizeHintRes(fraction))

/** "default" only at exactly 100%: the 5% steps either side say small or large. */
internal fun textSizeHintRes(fraction: Double): StringResource = when {
    // Float steps land a hair off 1.0, far less than a step.
    abs(fraction - 1.0) < 0.001 -> StringRes.reader_hint_default
    fraction < 1.0 -> StringRes.reader_hint_small
    else -> StringRes.reader_hint_large
}

@Composable
internal fun boldnessHint(fraction: Double): String = stringResource(
    when {
        fraction < 0.95 -> StringRes.reader_hint_light
        fraction > 1.05 -> StringRes.reader_hint_bold
        else -> StringRes.reader_hint_normal
    },
)

@Composable
internal fun marginHint(value: Int): String = stringResource(
    when {
        value <= 8 -> StringRes.reader_hint_narrow
        value <= 24 -> StringRes.reader_hint_medium
        else -> StringRes.reader_hint_wide
    },
)

@Composable
internal fun doubleTapHint(timeoutMs: Int): String = stringResource(
    when {
        timeoutMs <= 250 -> StringRes.reader_hint_fast
        timeoutMs >= 400 -> StringRes.reader_hint_relaxed
        else -> StringRes.reader_hint_normal
    },
)

@Composable
internal fun lineSpacingHint(value: Float): String = stringResource(
    when {
        value < 1.3f -> StringRes.reader_hint_tight
        value > 1.7f -> StringRes.reader_hint_loose
        else -> StringRes.reader_hint_normal
    },
)

@Composable
internal fun paragraphSpacingHint(value: Double): String = stringResource(
    if (value <= 0.0) StringRes.reader_hint_none else StringRes.reader_hint_normal,
)

// ---- Page color tiles ----

private val LightPageColor = Color(0xFFFFFFFF)
private val LightPageText = Color(0xFF221A13)
private val SepiaPageColor = Color(0xFFF1E4D3)
private val SepiaPageText = Color(0xFF5B4636)
private val DarkPageColor = Color(0xFF1F1A14)
private val DarkPageText = Color(0xFFE8DCCB)

/** Four tiles that preview the page colors. [enabledThemes] limits the choice in E-ink mode. */
@Composable
internal fun PageColorTiles(
    selected: ReaderThemeUiModel,
    enabledThemes: Set<ReaderThemeUiModel>,
    onSelected: (ReaderThemeUiModel) -> Unit,
) {
    val tiles = listOf(
        ReaderThemeUiModel.LIGHT,
        ReaderThemeUiModel.SEPIA,
        ReaderThemeUiModel.DARK,
        ReaderThemeUiModel.SYSTEM,
    )

    Row(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tiles.forEach { theme ->
            PageColorTile(
                theme = theme,
                selected = theme == selected,
                enabled = theme in enabledThemes,
                onClick = { onSelected(theme) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PageColorTile(
    theme: ReaderThemeUiModel,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style
    val shape = RoundedCornerShape(12.dp)
    // E-ink page choices are disabled on this route. Fade the individual paints on
    // wide web because the opacity layer crashes Skiko inside the scrolling card.
    val dimPaint = !enabled && LocalWebPointerLayout.current
    val paintOpacity = if (dimPaint) 0.4f else 1f
    fun Color.tileColor() = copy(alpha = alpha * paintOpacity)
    val label = when (theme) {
        ReaderThemeUiModel.LIGHT -> stringResource(StringRes.settings_theme_light)
        ReaderThemeUiModel.SEPIA -> stringResource(StringRes.settings_theme_sepia)
        ReaderThemeUiModel.DARK -> stringResource(StringRes.settings_theme_dark)
        ReaderThemeUiModel.SYSTEM -> stringResource(StringRes.reader_theme_match_app)
    }

    Column(
        modifier = modifier
            .alpha(if (enabled || dimPaint) 1f else 0.4f)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .clip(shape)
                .drawBehind { drawPageColorPreview(theme, paintOpacity) }
                .border(
                    width = if (selected) 2.5.dp else style.border,
                    color = (if (selected) colors.accent else colors.chipBorder).tileColor(),
                    shape = shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Aa",
                style = Ember.type.cardTitle.copy(fontSize = 18.sp),
                color = pageTextColor(theme).tileColor(),
                modifier = Modifier.noSessionReplay().clearAndSetSemantics {}, // sample text; the tile is named by its label
            )
        }
        Text(
            text = label,
            style = Ember.type.meta.copy(
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            ),
            color = (if (selected) colors.ink else colors.ink2).tileColor(),
            modifier = Modifier.padding(top = 6.dp),
            textAlign = TextAlign.Center, // wraps instead of clipping at large font sizes
        )
    }
}

private fun pageTextColor(theme: ReaderThemeUiModel): Color = when (theme) {
    ReaderThemeUiModel.LIGHT -> LightPageText
    ReaderThemeUiModel.SEPIA -> SepiaPageText
    ReaderThemeUiModel.DARK -> DarkPageText
    ReaderThemeUiModel.SYSTEM -> SepiaPageText
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPageColorPreview(
    theme: ReaderThemeUiModel,
    opacity: Float,
) {
    when (theme) {
        ReaderThemeUiModel.LIGHT -> drawRect(LightPageColor, alpha = opacity)
        ReaderThemeUiModel.SEPIA -> drawRect(SepiaPageColor, alpha = opacity)
        ReaderThemeUiModel.DARK -> drawRect(DarkPageColor, alpha = opacity)
        ReaderThemeUiModel.SYSTEM -> {
            drawRect(LightPageColor, alpha = opacity)
            val dark = Path().apply {
                moveTo(size.width, 0f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            clipPath(dark) { drawRect(DarkPageColor, alpha = opacity) }
        }
    }
}

// ---- Font chips ----

/** Horizontally scrolling font chips (wrapping on wide web with a mouse), each name in its own font, ending with an "add font" chip. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FontChips(
    fonts: List<FontFamilyUiModel>,
    selected: FontFamilyUiModel,
    onSelected: (FontFamilyUiModel) -> Unit,
    onAddFont: () -> Unit,
    onRemove: (FontFamilyUiModel) -> Unit,
) {
    val colors = Ember.colors
    val style = Ember.style
    var removing by remember { mutableStateOf<FontFamilyUiModel?>(null) }

    val chip: @Composable (FontFamilyUiModel) -> Unit = { font ->
            val isSelected = selected.cssValue == font.cssValue
            val shape = CircleShape
            val name = fontDisplayName(font)
            val color = if (isSelected) colors.onAccent else colors.ink
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .clipFill(if (isSelected) colors.accent else Color.Transparent, shape)
                    .border(style.border, if (isSelected) colors.accent else colors.chipBorder, shape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelected(font) })
                        .padding(start = 16.dp, end = if (font.isCustom) 4.dp else 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val drawn = font.browserDrawnLabel(name, 16.sp, color)
                    if (drawn != null) {
                        Image(bitmap = drawn, contentDescription = name)
                    } else {
                        Text(
                            text = name,
                            style = Ember.type.meta.copy(
                                fontSize = 16.sp,
                                fontFamily = font.toPreviewFontFamily(),
                            ),
                            color = color,
                            maxLines = 1,
                        )
                    }
                }
                if (font.isCustom) {
                    // Beside the radio, not in it, so screen readers and the keyboard reach it on its own.
                    val removeLabel = stringResource(StringRes.settings_font_remove, name)
                    EmberTooltip(removeLabel) {
                        Box(
                            Modifier.padding(end = 4.dp).size(36.dp)
                                .emberFocusRing(CircleShape, offset = 0.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { removing = font },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = removeLabel,
                                modifier = Modifier.size(18.dp),
                                tint = if (isSelected) colors.onAccent else colors.ink2,
                            )
                        }
                    }
                }
            }
        }
    val addChip: @Composable () -> Unit = {
            val label = stringResource(StringRes.settings_font_family_add)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .drawBehind {
                        drawCircle(
                            color = colors.ink2,
                            style = Stroke(
                                width = 1.5.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                            ),
                        )
                    }
                    .clickable(role = Role.Button, onClick = onAddFont),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = label,
                    modifier = Modifier.size(20.dp),
                    tint = colors.ink2,
                )
            }
        }
    if (LocalWebPointerLayout.current) {
        // Wide web with a mouse: the chips wrap, as Ember's chips do, so none is cut off at the edge.
        FlowRow(
            modifier = Modifier.padding(horizontal = LocalTabPadding.current),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            fonts.forEach { font -> key(font.id) { chip(font) } }
            addChip()
        }
    } else LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = LocalTabPadding.current),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(fonts, key = { font -> font.id }) { font -> chip(font) }
        item(key = "add_font") { addChip() }
    }
    removing?.let { font ->
        RemoveReaderFontDialog(fontDisplayName(font), { removing = null }) {
            removing = null
            onRemove(font)
        }
    }
}

@Composable
internal fun fontDisplayName(font: FontFamilyUiModel): String = when (font) {
    FontFamilyUiModel.DEFAULT -> stringResource(StringRes.reader_font_book)
    FontFamilyUiModel.SERIF -> stringResource(StringRes.settings_font_family_serif)
    FontFamilyUiModel.SANS_SERIF -> stringResource(StringRes.settings_font_family_sans_serif)
    FontFamilyUiModel.CURSIVE -> stringResource(StringRes.settings_font_family_cursive)
    FontFamilyUiModel.FANTASY -> stringResource(StringRes.settings_font_family_fantasy)
    FontFamilyUiModel.MONOSPACE -> stringResource(StringRes.settings_font_family_monospace)
    FontFamilyUiModel.ACCESSIBLE_DFA -> stringResource(StringRes.settings_font_family_accessible_dfa)
    FontFamilyUiModel.IA_WRITER_DUOSPACE -> stringResource(StringRes.settings_font_family_ia_writer_duospace)
    FontFamilyUiModel.OPEN_DYSLEXIC -> stringResource(StringRes.settings_font_family_open_dyslexic)
    else -> font.displayName ?: font.cssValue
}

// ---- Highlight color swatches ----

/** Preset swatches, with the custom color picker available in color themes. */
@Composable
internal fun HighlightColorSwatches(
    title: String,
    presets: List<Int>,
    selectedColor: Int,
    onColorSelected: (Int) -> Unit,
) {
    val colors = Ember.colors
    val allowsCustomColor = !Ember.style.isEink
    var showPicker by remember { mutableStateOf(false) }
    val isCustom = selectedColor !in presets

    // 48dp hit areas around the 40dp circles (QA-BUG-2356).
    Row(modifier = Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        presets.forEachIndexed { index, argb ->
            val isSelected = argb == selectedColor
            val name = highlightColorName(argb, index)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onColorSelected(argb) })
                    .semantics { contentDescription = name }
                    .padding(4.dp)
                    .clipFill(Color(argb), CircleShape)
                    .then(if (isSelected) Modifier.border(3.dp, colors.ink, CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null, // the swatch says "selected" itself
                        modifier = Modifier.size(20.dp),
                        tint = colors.ink,
                    )
                }
            }
        }
        if (!allowsCustomColor) return@Row
        Box(
            modifier = Modifier
                .size(48.dp)
                // Part of the radio group: selected while a custom colour is in use.
                .selectable(selected = isCustom, role = Role.RadioButton) { showPicker = true }
                .padding(4.dp)
                .clip(CircleShape)
                .then(if (isCustom) Modifier.background(Color(selectedColor)) else Modifier)
                .then(
                    if (isCustom) {
                        Modifier.border(3.dp, colors.ink, CircleShape)
                    } else {
                        Modifier.drawBehind {
                            drawCircle(
                                color = colors.ink2,
                                style = Stroke(
                                    width = 1.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                                ),
                            )
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = stringResource(StringRes.settings_custom_color),
                modifier = Modifier.size(20.dp),
                tint = if (isCustom) colors.ink else colors.ink2,
            )
        }
    }

    if (allowsCustomColor && showPicker) {
        ColorPickerDialog(
            title = title,
            initialColor = selectedColor,
            onColorSelected = { argb ->
                onColorSelected(argb)
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }
}

/** Spoken names of the preset swatches (PresetHighlightColors and EinkHighlightColors in ReaderSettingsTabs). */
private val HighlightColorNames = mapOf(
    0x80FFEB3B.toInt() to StringRes.settings_color_yellow,
    0x8081C784.toInt() to StringRes.settings_color_green,
    0x8064B5F6.toInt() to StringRes.settings_color_blue,
    0x80F48FB1.toInt() to StringRes.settings_color_pink,
    0x80FFB74D.toInt() to StringRes.settings_color_orange,
    0xFFE0E0E0.toInt() to StringRes.settings_color_gray_lightest,
    0xFFC0C0C0.toInt() to StringRes.settings_color_gray_light,
    0xFFA0A0A0.toInt() to StringRes.settings_color_gray,
    0xFF707070.toInt() to StringRes.settings_color_gray_dark,
    0xFF404040.toInt() to StringRes.settings_color_gray_darkest,
)

@Composable
private fun highlightColorName(argb: Int, index: Int): String =
    HighlightColorNames[argb]?.let { stringResource(it) }
        ?: stringResource(StringRes.settings_color_numbered, index + 1)

@Composable
private fun ColorPickerDialog(
    title: String,
    initialColor: Int,
    onColorSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Ember.colors
    val initialComposeColor = Color(initialColor)
    val controller = rememberColorPickerController()
    var selectedColor by remember { mutableStateOf(initialComposeColor) }

    EmberDialog(
        onDismissRequest = onDismiss,
        title = title,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clipFill(selectedColor, CircleShape)
                        .border(2.dp, colors.chipBorder, CircleShape),
                )
                Spacer(modifier = Modifier.height(16.dp))
                HsvColorPicker(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    controller = controller,
                    onColorChanged = { colorEnvelope ->
                        // Only update when the user interacts, not on the initial composition.
                        if (colorEnvelope.fromUser) {
                            selectedColor = colorEnvelope.color
                        }
                    },
                    initialColor = initialComposeColor,
                )
                // S10: the wheel has no semantics and cannot be moved by TalkBack. These two
                // sliders pick the same colours and move the wheel with them. Only while a
                // screen reader is on, so the dialog looks as designed otherwise.
                if (rememberScreenReaderOn()) {
                    val (hue, saturation, value) = hsvOf(selectedColor)
                    val pick = { h: Float, s: Float ->
                        selectedColor = Color.hsv(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), value, selectedColor.alpha)
                        controller.selectByHsv(h, s, value, selectedColor.alpha, fromUser = false)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    HsvSlider(
                        name = stringResource(StringRes.settings_color_hue),
                        state = stringResource(StringRes.settings_color_hue_value, hue.roundToInt()),
                        fraction = hue / 360f,
                        onChange = { pick(it * 360f, saturation) },
                    )
                    HsvSlider(
                        name = stringResource(StringRes.settings_color_saturation),
                        state = stringResource(StringRes.settings_color_saturation_value, (saturation * 100).roundToInt()),
                        fraction = saturation,
                        onChange = { pick(hue, it) },
                    )
                }
            }
        },
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.general_cancel),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
            EmberDialogAction(
                label = stringResource(StringRes.general_ok),
                style = EmberDialogActionStyle.Main,
                onClick = {
                    val argb = ((selectedColor.alpha * 255).toInt() shl 24) or
                        ((selectedColor.red * 255).toInt() shl 16) or
                        ((selectedColor.green * 255).toInt() shl 8) or
                        (selectedColor.blue * 255).toInt()
                    onColorSelected(argb)
                },
            ),
        ),
    )
}

@Composable
private fun HsvSlider(name: String, state: String, fraction: Float, onChange: (Float) -> Unit) {
    Slider(
        value = fraction,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = name
            stateDescription = state
        },
    )
}

/** Pill tabs as in Contents (equal segments, the selected one filled), with a divider under them. */
@Composable
internal fun ReaderTabRow(
    tabs: List<Pair<ReaderSettingsTab, String>>,
    selected: ReaderSettingsTab,
    onSelected: (ReaderSettingsTab) -> Unit,
) {
    val colors = Ember.colors
    val style = Ember.style
    val shape = CircleShape
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .clipFill(colors.bg, shape)
                .border(style.border, colors.chipBorder, shape)
                .padding(3.dp)
                .selectableGroup(),
        ) {
            tabs.forEach { (tab, label) ->
                val isSelected = tab == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clipFill(
                            when {
                                isSelected && style.isEink -> colors.ink
                                isSelected -> colors.accent
                                else -> Color.Transparent
                            },
                            shape,
                        )
                        .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelected(tab) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        color = when {
                            isSelected && style.isEink -> colors.surface
                            isSelected -> colors.onAccent
                            else -> colors.ink2
                        },
                        maxLines = 1,
                    )
                }
            }
        }
        HorizontalDivider(thickness = style.border, color = colors.line)
    }
}

/** Draws a dashed vertical line, used between the tap zones. */
internal fun Modifier.dashedDividerAt(fraction: Float, color: Color): Modifier = drawBehind {
    val x = size.width * fraction
    drawLine(
        color = color,
        start = Offset(x, 0f),
        end = Offset(x, size.height),
        strokeWidth = 1.5.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
    )
}

@Composable
internal fun RemoveReaderFontDialog(fontName: String, onDismiss: () -> Unit, onRemove: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.settings_font_remove_title, fontName),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.settings_font_remove_confirm),
                style = EmberDialogActionStyle.Destructive,
                onClick = onRemove,
            ),
            EmberDialogAction(
                label = stringResource(StringRes.general_cancel),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
        ),
        content = {
            Text(
                stringResource(StringRes.settings_font_remove_message, stringResource(StringRes.reader_font_book)),
                style = Ember.type.meta,
                color = Ember.colors.ink2,
            )
        },
    )
}
