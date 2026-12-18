package com.retro99.reader.ui.reader.saved

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.GTranslate
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.QuestionAnswer
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.saved.ui.selection.SelectionShortcut
import com.retro99.saved.ui.selection.selectionShortcutLabel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.cast_this_is_label
import resources.translations.selection_menu_customize
import resources.translations.selection_menu_full_entry

private val cellGap = 4.dp
private val iconSize = 18.dp
private val labelGap = 8.dp
private val cellPadding = 10.dp
private val actionShape = RoundedCornerShape(10.dp)
private val wordSeparator = Regex("\\s+")

@Composable
internal fun SelectionOverflowActions(
    actions: List<SelectionShortcut>,
    fullEntry: Boolean,
    onAction: (SelectionShortcut) -> Unit,
) {
    val labels = actions.map { action ->
        if (fullEntry && action == SelectionShortcut.LookUp) stringResource(StringRes.selection_menu_full_entry)
        else selectionShortcutLabel(action)
    }
    val textStyle = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labelWidth = with(density) {
            ((maxWidth - cellGap) / 2 - cellPadding * 2 - iconSize - labelGap).roundToPx() - 1
        }
        val twoColumns = remember(labelWidth, labels, measure, textStyle) {
            labelWidth > 0 && labels.all { label ->
                label.split(wordSeparator).all { word ->
                    measure.measure(AnnotatedString(word), textStyle, softWrap = false).size.width <= labelWidth
                } && !measure.measure(
                    AnnotatedString(label), textStyle, maxLines = 2,
                    constraints = Constraints(maxWidth = labelWidth),
                ).hasVisualOverflow
            }
        }
        val columns = if (twoColumns) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            labels.indices.chunked(columns).forEach { indices ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(cellGap)) {
                    indices.forEach { index ->
                        val action = actions[index]
                        val semantics = if (action == SelectionShortcut.ThisIs) {
                            val label = stringResource(StringRes.cast_this_is_label)
                            Modifier.semantics { contentDescription = label }
                        } else Modifier
                        SelectionOverflowButton(labels[index], action.overflowIcon(), { onAction(action) },
                            modifier = Modifier.weight(1f).then(semantics))
                    }
                    if (columns == 2 && indices.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun SelectionOverflowCustomize(onClick: () -> Unit) {
    EmberRowDivider(Modifier)
    SelectionOverflowButton(
        stringResource(StringRes.selection_menu_customize), Icons.Outlined.Tune, onClick,
        modifier = Modifier.fillMaxWidth(), accent = true,
    ) {
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null,
            tint = Ember.colors.accentText, modifier = Modifier.size(iconSize))
    }
}

@Composable
private fun SelectionOverflowButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = Ember.colors
    Row(
        modifier.heightIn(min = 48.dp)
            .emberFocusRing(actionShape).clip(actionShape).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = cellPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(labelGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (accent) colors.accentText else colors.ink2,
            modifier = Modifier.size(iconSize))
        Text(label, style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold),
            color = if (accent) colors.accentText else colors.ink, modifier = Modifier.weight(1f))
        trailing()
    }
}

private fun SelectionShortcut.overflowIcon(): ImageVector = when (this) {
    SelectionShortcut.Highlight -> Icons.Outlined.BorderColor
    SelectionShortcut.Copy -> Icons.Outlined.ContentCopy
    SelectionShortcut.LookUp -> Icons.Outlined.MenuBook
    SelectionShortcut.Listen -> Icons.Outlined.Headphones
    SelectionShortcut.Note -> Icons.Outlined.EditNote
    SelectionShortcut.Search -> Icons.Outlined.Search
    SelectionShortcut.Share -> Icons.Outlined.Share
    SelectionShortcut.QuoteCard -> Icons.Outlined.FormatQuote
    SelectionShortcut.Translate -> Icons.Outlined.Translate
    SelectionShortcut.TranslateSentence -> Icons.Outlined.GTranslate
    SelectionShortcut.ThisIs -> Icons.Outlined.Person
    SelectionShortcut.Ask -> Icons.Outlined.QuestionAnswer
    SelectionShortcut.FixPronunciation -> Icons.Outlined.RecordVoiceOver
    SelectionShortcut.SaveWord -> Icons.Outlined.BookmarkAdd
}
