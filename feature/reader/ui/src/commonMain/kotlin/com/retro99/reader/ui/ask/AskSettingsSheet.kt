package com.retro99.reader.ui.ask

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberChip
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.reader.domain.ask.AskConfigProblem
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.reader.domain.ask.AskSettings
import com.retro99.translations.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.*

/** The addresses the chips fill in. The model name is left to the reader: names change faster than this list. */
internal enum class AskPreset(val url: String) {
    OPENAI("https://api.openai.com/v1"),
    OPENROUTER("https://openrouter.ai/api/v1"),
    OLLAMA("http://localhost:11434/v1"),
    LM_STUDIO("http://localhost:1234/v1"),
}

internal fun askProblemText(problem: AskConfigProblem): StringResource = when (problem) {
    AskConfigProblem.NO_URL -> StringRes.ask_problem_no_url
    AskConfigProblem.BAD_URL -> StringRes.ask_problem_bad_url
    AskConfigProblem.INSECURE_URL -> StringRes.ask_problem_insecure
    AskConfigProblem.NO_MODEL -> StringRes.ask_problem_no_model
    AskConfigProblem.KEY_UNREADABLE -> StringRes.ask_problem_key_unreadable
}

/** The setup of "Ask this book": the AI service the reader types in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskSettingsSheet(onDismiss: () -> Unit, settings: AskSettings = koinInject()) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var hadService by remember { mutableStateOf(false) }
    // The stored key could not be read back (the browser lost the key that sealed it): say so until a key is typed.
    var keyLost by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var tried by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    LaunchedEffect(settings) {
        val current = settings.current()
        url = current.baseUrl; model = current.model; key = current.apiKey
        hadService = current.baseUrl.isNotBlank()
        keyLost = current.keyUnreadable
        loaded = true
    }
    val config = AskServiceConfig(url, model, key)
    val problem = config.problem()
    val title = stringResource(StringRes.ask_title)
    EmberBottomSheet(onDismiss = onDismiss, modifier = Modifier.semantics { paneTitle = title }) {
        Column(Modifier.fillMaxWidth().imePadding().heightIn(max = 640.dp).padding(horizontal = 24.dp).padding(bottom = 20.dp)) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = Ember.type.screenTitle, color = Ember.colors.ink, modifier = Modifier.semantics { heading() })
            Text(stringResource(StringRes.ask_service_title), color = Ember.colors.ink, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            Text(stringResource(StringRes.ask_service_desc), color = Ember.colors.ink2, fontSize = 14.sp, lineHeight = 20.sp)
            // Two by two, so the four never wrap three and one (QA-BUG-2306).
            AskPreset.entries.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { preset ->
                        val name = stringResource(when (preset) {
                            AskPreset.OPENAI -> StringRes.ask_preset_openai
                            AskPreset.OPENROUTER -> StringRes.ask_preset_openrouter
                            AskPreset.OLLAMA -> StringRes.ask_preset_ollama
                            AskPreset.LM_STUDIO -> StringRes.ask_preset_lmstudio
                        })
                        EmberChip(name, selected = url.trim().trimEnd('/') == preset.url, role = Role.RadioButton, onClick = { url = preset.url }, modifier = Modifier.weight(1f))
                    }
                }
            }
            val urlProblem = tried && problem in setOf(AskConfigProblem.NO_URL, AskConfigProblem.BAD_URL, AskConfigProblem.INSECURE_URL)
            EmberTextField(
                value = url, onValueChange = { url = it; tried = false }, label = stringResource(StringRes.ask_field_url),
                isError = urlProblem, errorText = problem?.takeIf { urlProblem }?.let { stringResource(askProblemText(it)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
            )
            val modelProblem = tried && problem == AskConfigProblem.NO_MODEL
            EmberTextField(
                value = model, onValueChange = { model = it; tried = false }, label = stringResource(StringRes.ask_field_model),
                isError = modelProblem, errorText = if (modelProblem) stringResource(StringRes.ask_problem_no_model) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
            )
            EmberTextField(
                value = key, onValueChange = { key = it }, label = stringResource(StringRes.ask_field_key),
                helperText = stringResource(StringRes.ask_key_help),
                isError = keyLost && key.isBlank(), errorText = if (keyLost && key.isBlank()) config.host?.let { stringResource(StringRes.ask_problem_key_unreadable_for, it) } ?: stringResource(StringRes.ask_problem_key_unreadable) else null,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                trailing = {
                    EmberButton(
                        stringResource(if (showKey) StringRes.ask_key_hide else StringRes.ask_key_show), { showKey = !showKey },
                        style = EmberButtonStyle.Text, compact = true,
                    )
                },
            )
            Text(stringResource(StringRes.ask_privacy_line), color = Ember.colors.ink2, fontSize = 13.sp, lineHeight = 18.sp)
            if (failed) Text(stringResource(StringRes.ask_error_bad), color = Ember.colors.destructive, fontSize = 13.sp)
            Text(stringResource(StringRes.ask_coming_device), color = Ember.colors.ink2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        // Pinned under the scroll: Save is always fully visible (QA-BUG-2306 2347).
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EmberButton(
                stringResource(StringRes.ask_save),
                onClick = {
                    tried = true
                    if (problem == null && !saving) {
                        saving = true
                        scope.launch {
                            try { settings.save(config); onDismiss() }
                            catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { failed = true; saving = false }
                        }
                    }
                },
                enabled = loaded, loading = saving, modifier = Modifier.fillMaxWidth(),
            )
            if (hadService) EmberButton(
                stringResource(StringRes.ask_remove),
                onClick = { confirmRemove = true },
                style = EmberButtonStyle.Outline, destructive = true, modifier = Modifier.fillMaxWidth(),
            )
        }
        }
    }
    if (confirmRemove) RemoveAskServiceDialog({ confirmRemove = false }) {
        confirmRemove = false
        scope.launch { settings.clear(); onDismiss() }
    }
}

@Composable
internal fun RemoveAskServiceDialog(onDismiss: () -> Unit, onRemove: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.ask_remove_title),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), onClick = onDismiss),
            EmberDialogAction(stringResource(StringRes.ask_remove_confirm), EmberDialogActionStyle.Destructive, onClick = onRemove),
        ),
    ) { EmberDialogBody(stringResource(StringRes.ask_remove_body)) }
}
