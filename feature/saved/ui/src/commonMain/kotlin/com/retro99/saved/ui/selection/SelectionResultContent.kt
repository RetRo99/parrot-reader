package com.retro99.saved.ui.selection

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.saved.ui.dictionary.DictionaryPill
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.selection_menu_full_entry
import resources.translations.selection_menu_show_menu

@Composable
fun Modifier.selectionResultSurface(eink: Boolean = Ember.style.isEink): Modifier {
    val colors = Ember.colors
    val shape = RoundedCornerShape(20.dp)
    // The reader popup has a flat outline in every theme.
    return clipFill(colors.surface, shape)
        .border(if (eink) 2.dp else 1.dp, if (eink) colors.ink else colors.chipBorder, shape)
}

@Composable
fun SelectionResultContent(title: String, description: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(title, color = Ember.colors.ink, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(description, color = Ember.colors.ink2, fontSize = 15.sp, lineHeight = 20.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun QuickLookupActions(onFullEntry: (() -> Unit)?, onShowMenu: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DictionaryPill(stringResource(StringRes.selection_menu_full_entry), onFullEntry ?: {}, Modifier.weight(1f),
            enabled = onFullEntry != null, accentLabel = true)
        DictionaryPill(stringResource(StringRes.selection_menu_show_menu), onShowMenu, Modifier.weight(1f))
    }
}

/** A translation block always shows its speaker, even if a voice is unavailable. */
@Composable
fun TranslationResultBlock(
    label: String, text: String, playLabel: String, canPlay: Boolean,
    modifier: Modifier = Modifier.padding(top = 16.dp), onPlay: () -> Unit,
) {
    Column(Modifier.noSessionReplay().then(modifier)) {
        Text(label, color = Ember.colors.ink2, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = Ember.colors.ink, fontSize = 17.sp, lineHeight = 24.sp,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 8.dp))
            IconButton(onClick = onPlay, enabled = canPlay, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Outlined.VolumeUp, contentDescription = playLabel,
                    tint = if (canPlay) Ember.colors.accentText else Ember.colors.ink2)
            }
        }
    }
}
