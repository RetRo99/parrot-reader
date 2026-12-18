package com.retro99.saved.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.positions_loading
import resources.translations.saved_a9_clear
import resources.translations.saved_a9_empty
import resources.translations.saved_a9_no_matches
import resources.translations.saved_a9_restore

/** Saved's collection state; reader-local empty states keep their bookmark action. */
@Composable
internal fun SavedCollectionNotice(
    loading: Boolean,
    empty: Boolean,
    onRestore: (() -> Unit)?,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (loading) {
            if (Ember.style.isEink) {
                Text(stringResource(StringRes.positions_loading), color = Ember.colors.ink2)
            } else {
                Column(Modifier.fillMaxWidth().noSessionReplay().clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(3) { Spacer(Modifier.fillMaxWidth().height(88.dp).background(Ember.colors.track)) }
                }
            }
        } else {
            Text(stringResource(if (empty) StringRes.saved_a9_empty else StringRes.saved_a9_no_matches),
                color = Ember.colors.ink2, style = Ember.type.meta, textAlign = TextAlign.Center)
            val action = if (empty) onRestore else onClear
            if (action != null) {
                EmberButton(
                    text = stringResource(if (empty) StringRes.saved_a9_restore else StringRes.saved_a9_clear),
                    onClick = action,
                    style = EmberButtonStyle.Soft,
                )
            }
        }
    }
}
