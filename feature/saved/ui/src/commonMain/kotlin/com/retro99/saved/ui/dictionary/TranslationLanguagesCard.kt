package com.retro99.saved.ui.dictionary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.translations.StringRes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.langmode_models_browser
import resources.translations.langmode_models_delete
import resources.translations.dictionary_cancel
import resources.translations.langmode_models_delete_a11y
import resources.translations.langmode_models_delete_body
import resources.translations.langmode_models_delete_body_size
import resources.translations.langmode_models_delete_row
import resources.translations.langmode_models_delete_title
import resources.translations.langmode_models_empty
import resources.translations.langmode_models_row
import resources.translations.langmode_models_title

/** Reader settings, under Dictionary: the translation languages on this device, each with Delete. Hidden where nothing translates on the device. */
@Composable
fun TranslationLanguagesCard(platform: TranslationPlatform = koinInject()) {
    val translator = platform.translator
    if (!translator.available) return
    var downloaded by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(Unit) { downloaded = translator.downloaded() }
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf<String?>(null) }
    confirming?.let { language ->
        val name = com.retro99.base.ui.translate.languageDisplayName(language)
        val mb = translator.modelSizeMb(language)
        DeleteTranslationLanguageDialog(name, mb, { confirming = null }) {
            confirming = null
            scope.launch { translator.delete(language); downloaded = translator.downloaded() }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(StringRes.langmode_models_title), style = Ember.type.cardTitle, color = Ember.colors.ink, modifier = Modifier.semantics { heading() })
        val languages = downloaded
        if (languages.isNullOrEmpty()) {
            if (languages != null) Text(stringResource(StringRes.langmode_models_empty), color = Ember.colors.ink2, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
        } else {
            languages.sorted().forEach { language ->
                val name = com.retro99.base.ui.translate.languageDisplayName(language)
                val mb = translator.modelSizeMb(language)
                val deleteLabel = stringResource(StringRes.langmode_models_delete_a11y, name)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (mb != null && mb > 0) stringResource(StringRes.langmode_models_row, name, mb) else name, color = Ember.colors.ink, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    if (translator.canDelete) {
                        EmberButton(stringResource(StringRes.langmode_models_delete_row), { confirming = language },
                            Modifier.semantics { contentDescription = deleteLabel }, style = EmberButtonStyle.Outline, destructive = true, compact = true)
                    }
                }
            }
            if (!translator.canDelete) Text(stringResource(StringRes.langmode_models_browser), color = Ember.colors.ink2, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** The platform's translator, reachable from common Compose code (same reason as [LookupPlatform]). */
@org.koin.core.annotation.Single
class TranslationPlatform(@org.koin.core.annotation.Provided val translator: SentenceTranslator)

@Composable
internal fun DeleteTranslationLanguageDialog(name: String, mb: Int?, onDismiss: () -> Unit, onDelete: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.langmode_models_delete_title, name),
        body = androidx.compose.ui.text.AnnotatedString(
            if (mb != null && mb > 0) stringResource(StringRes.langmode_models_delete_body_size, mb) else stringResource(StringRes.langmode_models_delete_body)),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.dictionary_cancel), onClick = onDismiss),
            EmberDialogAction(stringResource(StringRes.langmode_models_delete), EmberDialogActionStyle.Destructive, onClick = onDelete),
        ),
    )
}
