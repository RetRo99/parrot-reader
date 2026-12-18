package com.retro99.reader.ui.pen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.compose.clipFill
import com.retro99.reader.domain.pen.PenPalette
import com.retro99.reader.domain.pen.PenTool
import com.retro99.reader.domain.pen.PenWidth
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.ui.label
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_pen_color_ink
import resources.translations.reader_pen_done
import resources.translations.reader_pen_load_failed
import resources.translations.reader_pen_move_hint
import resources.translations.reader_pen_redo
import resources.translations.reader_pen_stylus_hint
import resources.translations.reader_pen_tool_eraser
import resources.translations.reader_pen_tool_move
import resources.translations.reader_pen_tool_pen
import resources.translations.reader_pen_toolbar
import resources.translations.reader_pen_undo
import resources.translations.reader_pen_width_medium
import resources.translations.reader_pen_width_thick
import resources.translations.reader_pen_width_thin

/** The pen tools, in place of the reader's bars while pen mode is on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PenToolbar(mode: PenMode, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) { PenToolbarContent(mode, wide = maxWidth >= WIDE_TOOLBAR) }
}

/** From this width (a phone sideways, a tablet) the inks join the undo and width row: one row less over the page. */
private val WIDE_TOOLBAR = 600.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PenToolbarContent(mode: PenMode, wide: Boolean, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val toolbarName = stringResource(StringRes.reader_pen_toolbar)
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.surface)
            .semantics { contentDescription = toolbarName },
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EmberSegmented(
                options = PenTool.entries,
                selected = mode.tool,
                label = {
                    stringResource(
                        when (it) {
                            PenTool.Pen -> StringRes.reader_pen_tool_pen
                            PenTool.Eraser -> StringRes.reader_pen_tool_eraser
                            PenTool.Move -> StringRes.reader_pen_tool_move
                        },
                    )
                },
                onSelect = { mode.tool = it },
                segmentHeight = 48.dp,
            )
            if (mode.tool == PenTool.Pen && !wide) {
                Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { Inks(mode) }
            }
            val hint = when {
                mode.loadFailed -> StringRes.reader_pen_load_failed
                mode.tool == PenTool.Move -> StringRes.reader_pen_move_hint
                mode.tool == PenTool.Pen && mode.stylusSeen -> StringRes.reader_pen_stylus_hint
                else -> null
            }
            if (hint != null) {
                Text(
                    stringResource(hint),
                    style = Ember.type.meta,
                    color = if (mode.loadFailed) colors.destructive else colors.ink2,
                )
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val undo = stringResource(StringRes.reader_pen_undo)
                IconButton(onClick = mode.undo, enabled = mode.canUndo, modifier = Modifier.size(48.dp).semantics { contentDescription = undo }) {
                    Icon(
                        Icons.AutoMirrored.Filled.Undo,
                        contentDescription = null,
                        tint = if (mode.canUndo) colors.ink else colors.ink2.copy(alpha = 0.4f),
                    )
                }
                val redo = stringResource(StringRes.reader_pen_redo)
                IconButton(onClick = mode.redo, enabled = mode.canRedo, modifier = Modifier.size(48.dp).semantics { contentDescription = redo }) {
                    Icon(
                        Icons.AutoMirrored.Filled.Redo,
                        contentDescription = null,
                        tint = if (mode.canRedo) colors.ink else colors.ink2.copy(alpha = 0.4f),
                    )
                }
                if (mode.tool == PenTool.Pen && wide) {
                    Row(Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) { Inks(mode) }
                }
                if (mode.tool == PenTool.Pen) {
                    Row(Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                        PenWidth.entries.forEach { width ->
                            WidthDot(width = width, selected = width == mode.width, onClick = { mode.width = width })
                        }
                    }
                }
                EmberButton(
                    text = stringResource(StringRes.reader_pen_done),
                    onClick = { mode.active = false },
                    modifier = Modifier.widthIn(min = 48.dp),
                    style = EmberButtonStyle.Primary,
                    compact = true,
                )
            }
        }
    }
}

@Composable
private fun Inks(mode: PenMode) {
    PenPalette.inks.forEachIndexed { index, argb ->
        InkSwatch(argb = argb, name = inkName(index), selected = index == mode.colorIndex, onClick = { mode.colorIndex = index })
    }
}

@Composable
private fun inkName(index: Int): String =
    if (index == 0) stringResource(StringRes.reader_pen_color_ink) else HighlightColor.entries[index - 1].label()

@Composable
private fun InkSwatch(argb: Long, name: String, selected: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    Box(
        Modifier
            .size(48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clipFill(Color(argb), CircleShape)
                // A hairline on the unselected inks: the black one vanishes on a dark toolbar without it.
                .then(Modifier.border(if (selected) 3.dp else 1.dp, if (selected) colors.ink else colors.ink2.copy(alpha = 0.6f), CircleShape)),
        )
    }
}

@Composable
private fun WidthDot(width: PenWidth, selected: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    val name = stringResource(
        when (width) {
            PenWidth.Thin -> StringRes.reader_pen_width_thin
            PenWidth.Medium -> StringRes.reader_pen_width_medium
            PenWidth.Thick -> StringRes.reader_pen_width_thick
        },
    )
    val dot = when (width) {
        PenWidth.Thin -> 6.dp
        PenWidth.Medium -> 12.dp
        PenWidth.Thick -> 20.dp
    }
    Box(
        Modifier
            .size(48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .then(if (selected) Modifier.border(2.dp, colors.accent, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(dot).clipFill(colors.ink, CircleShape))
        }
    }
}
