package com.retro99.reader.ui.reader

import resources.translations.general_close
import resources.translations.pronunciation_add
import resources.translations.pronunciation_all
import resources.translations.pronunciation_all_help
import resources.translations.pronunciation_delete
import resources.translations.pronunciation_delete_a11y
import resources.translations.pronunciation_edit_a11y
import resources.translations.pronunciation_empty
import resources.translations.pronunciation_hear
import resources.translations.pronunciation_hear_unavailable
import resources.translations.pronunciation_note
import resources.translations.pronunciation_save
import resources.translations.pronunciation_scope_book
import resources.translations.pronunciation_scope_series
import resources.translations.pronunciation_series
import resources.translations.pronunciation_series_help
import resources.translations.pronunciation_sounds
import resources.translations.pronunciation_sounds_help
import resources.translations.pronunciation_title
import resources.translations.pronunciation_word
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.reader.domain.pronunciation.PronunciationScope
import com.retro99.reader.domain.pronunciation.ScopedPronunciationRule
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource

/**
 * The pronunciation sheet: the form for one word (what it says, how it sounds, Hear, Save, and how far it reaches) or,
 * behind it, the book's list of fixes to edit and delete.
 */
@Composable
internal fun PronunciationSheet(ui: PronunciationUi, onAction: (PronunciationAction) -> Unit) {
    val colors = Ember.colors
    ReaderSheet(docked = false, onDismiss = { onAction(PronunciationAction.Close) }, footer = null, dismissInContent = true) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.94f)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(StringRes.pronunciation_title),
                        style = Ember.type.screenTitle.copy(fontSize = 24.sp, lineHeight = 32.sp),
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onAction(PronunciationAction.Close) }, modifier = Modifier.offset(x = 12.dp).size(48.dp)) {
                        Icon(Icons.Default.Close, stringResource(StringRes.general_close), tint = colors.ink)
                    }
                }
                Spacer(Modifier.height(12.dp))
                val form = ui.form
                if (form != null) PronunciationFormBody(form, ui.hasSeries, onAction) else PronunciationListBody(ui, onAction)
            }
        }
    }
}

@Composable
private fun PronunciationFormBody(form: PronunciationForm, hasSeries: Boolean, onAction: (PronunciationAction) -> Unit) {
    val colors = Ember.colors
    EmberTextField(
        value = form.word,
        onValueChange = { onAction(PronunciationAction.SetWord(it)) },
        label = stringResource(StringRes.pronunciation_word),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    EmberTextField(
        value = form.sounds,
        onValueChange = { onAction(PronunciationAction.SetSounds(it)) },
        label = stringResource(StringRes.pronunciation_sounds),
        helperText = stringResource(StringRes.pronunciation_sounds_help),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (form.canSave) onAction(PronunciationAction.Save) }),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    if (hasSeries) {
        EmberSwitchRow(
            title = stringResource(StringRes.pronunciation_series),
            subtitle = stringResource(StringRes.pronunciation_series_help),
            checked = form.series || form.allBooks,
            enabled = !form.allBooks,
            onCheckedChange = { onAction(PronunciationAction.SetSeries(it)) },
        )
    }
    EmberSwitchRow(
        title = stringResource(StringRes.pronunciation_all),
        subtitle = stringResource(StringRes.pronunciation_all_help),
        checked = form.allBooks,
        onCheckedChange = { onAction(PronunciationAction.SetAllBooks(it)) },
    )
    Spacer(Modifier.height(8.dp))
    Text(stringResource(StringRes.pronunciation_note), color = colors.ink2, fontSize = 14.sp)
    if (form.hearUnavailable) {
        Spacer(Modifier.height(8.dp))
        Text(stringResource(StringRes.pronunciation_hear_unavailable), color = colors.ink2, fontSize = 14.sp)
    }
    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        EmberButton(
            text = stringResource(StringRes.pronunciation_hear),
            onClick = { onAction(PronunciationAction.Hear) },
            style = EmberButtonStyle.Outline,
            enabled = form.sounds.isNotBlank(),
            modifier = Modifier.weight(1f),
        )
        EmberButton(
            text = stringResource(StringRes.pronunciation_save),
            onClick = { onAction(PronunciationAction.Save) },
            enabled = form.canSave,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PronunciationListBody(ui: PronunciationUi, onAction: (PronunciationAction) -> Unit) {
    val colors = Ember.colors
    if (ui.rules.isEmpty()) {
        Text(stringResource(StringRes.pronunciation_empty), color = colors.ink2, fontSize = 15.sp)
    }
    ui.rules.forEach { scoped -> PronunciationRuleRow(scoped, onAction) }
    Spacer(Modifier.height(12.dp))
    EmberButton(
        text = stringResource(StringRes.pronunciation_add),
        onClick = { onAction(PronunciationAction.OpenForm("")) },
        style = EmberButtonStyle.Soft,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PronunciationRuleRow(scoped: ScopedPronunciationRule, onAction: (PronunciationAction) -> Unit) {
    val colors = Ember.colors
    val editLabel = stringResource(StringRes.pronunciation_edit_a11y, scoped.rule.word)
    val deleteLabel = stringResource(StringRes.pronunciation_delete_a11y, scoped.rule.word)
    val scopeLabel = stringResource(
        when (scoped.scope) {
            PronunciationScope.Book -> StringRes.pronunciation_scope_book
            PronunciationScope.Series -> StringRes.pronunciation_scope_series
            PronunciationScope.All -> StringRes.pronunciation_all
        },
    )
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier
                .weight(1f)
                .clickable(role = Role.Button) { onAction(PronunciationAction.Edit(scoped)) }
                .semantics { contentDescription = editLabel }
                .padding(vertical = 8.dp),
        ) {
            Text("${scoped.rule.word} → ${scoped.rule.sounds}", color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(scopeLabel, color = colors.ink2, fontSize = 14.sp)
        }
        EmberButton(
            text = stringResource(StringRes.pronunciation_delete),
            onClick = { onAction(PronunciationAction.Delete(scoped)) },
            style = EmberButtonStyle.Text,
            compact = true,
            modifier = Modifier.semantics { contentDescription = deleteLabel },
        )
    }
}
