package com.retro99.reader.ui.reader

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.expandedState
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.clipFill
import com.retro99.reader.domain.tts.endpoint.SpeechConfigProblem
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointSettings
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.domain.tts.endpoint.SpeechResult
import com.retro99.reader.domain.tts.endpoint.SpeechServerKind
import com.retro99.reader.domain.tts.endpoint.withKind
import com.retro99.reader.domain.tts.endpoint.speechKeyFor
import com.retro99.reader.domain.tts.endpoint.speechTypedKeyAfterAddressChange
import com.retro99.reader.ui.tts.ENDPOINT_VOICE_ID
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.translations.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.*

internal fun speechProblemText(problem: SpeechConfigProblem): StringResource = when (problem) {
    SpeechConfigProblem.NO_URL -> StringRes.endpoint_problem_no_url
    SpeechConfigProblem.BAD_URL -> StringRes.endpoint_problem_bad_url
    SpeechConfigProblem.INSECURE_URL -> StringRes.endpoint_problem_insecure
    SpeechConfigProblem.NO_MODEL -> StringRes.endpoint_problem_no_model
    SpeechConfigProblem.NO_VOICE -> StringRes.endpoint_problem_no_voice
    SpeechConfigProblem.KEY_UNREADABLE -> StringRes.endpoint_problem_key_unreadable
    SpeechConfigProblem.NO_KEY -> StringRes.endpoint_problem_no_key
}

/** The plain sentence for a failure of the speech server, the same words the reader's screen uses. */
internal fun speechFailureText(failure: SpeechFailure): StringResource = when (failure) {
    SpeechFailure.UNAUTHORIZED -> StringRes.reader_tts_endpoint_key_refused
    SpeechFailure.TIMEOUT -> StringRes.reader_tts_endpoint_timeout
    SpeechFailure.LOCAL_NETWORK_ONLY -> StringRes.reader_tts_endpoint_local_only
    SpeechFailure.NETWORK, SpeechFailure.INSECURE, SpeechFailure.NOT_FOUND -> StringRes.reader_tts_endpoint_unreachable
    else -> StringRes.reader_tts_endpoint_failed
}

/**
 * The "Your own speech server" part of the Voices sheet: the setup, and the one voice it gives. The voice row is shown from the
 * setup itself (not from the voice list), so it appears the moment the setup is saved.
 */
@Composable
internal fun SpeechServerCard(
    voices: List<TtsVoice>,
    selectedVoiceId: String?,
    previewingVoiceKey: String?,
    isPreviewPlaying: Boolean,
    isEink: Boolean,
    previewText: String,
    onVoiceSelected: (String?) -> Unit,
    onPreviewVoice: (String?, String) -> Unit,
    onStopPreview: () -> Unit,
    onChanged: () -> Unit,
    onOpenSetup: (() -> Unit)? = null,
    settings: SpeechEndpointSettings = koinInject(),
) {
    val colors = Ember.colors
    val config by settings.config.collectAsState(SpeechEndpointConfig())
    val host = config.host
    val origin = config.origin
    val noticeFlow = remember(settings, origin) { origin?.let { settings.noticeAccepted(it) } ?: flowOf(false) }
    val accepted by noticeFlow.collectAsState(false)
    var showSetup by remember { mutableStateOf(false) }
    val problem = config.problem()
    val shape = RoundedCornerShape(20.dp)
    val editLabel = stringResource(StringRes.endpoint_a11y_edit)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        VoicesSectionLabel(stringResource(StringRes.endpoint_card_title))
        Text(stringResource(StringRes.endpoint_card_intro), color = colors.ink2, fontSize = 14.sp)
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .clipFill(colors.surface, shape)
                .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.ink else colors.line, shape),
        ) {
            if (problem == null) {
                val voice = voices.firstOrNull { it.id == ENDPOINT_VOICE_ID }
                VoiceRow(
                    title = config.voice.trim(),
                    caption = if (accepted) "${host.orEmpty()} · ${config.model.trim()}" else stringResource(StringRes.endpoint_card_confirm),
                    selected = selectedVoiceId == ENDPOINT_VOICE_ID,
                    available = true,
                    isEink = isEink,
                    isPreviewing = previewingVoiceKey == ENDPOINT_VOICE_ID,
                    isPreviewPlaying = isPreviewPlaying,
                    // Before the notice is accepted on this phone nothing is sent, so the row opens the setup instead of selecting.
                    onSelect = { if (accepted) onVoiceSelected(voice?.id ?: ENDPOINT_VOICE_ID) else { onOpenSetup?.invoke() ?: run { showSetup = true } } },
                    onPreview = { onPreviewVoice(ENDPOINT_VOICE_ID, previewText) },
                    onStopPreview = onStopPreview,
                    hasPreview = accepted,
                )
            } else if (config.baseUrl.isNotBlank()) {
                Text(
                    stringResource(speechProblemText(problem)),
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    color = colors.destructive,
                    fontSize = 14.sp,
                )
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (config.baseUrl.isBlank()) Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(stringResource(StringRes.endpoint_card_not_set_up), color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(StringRes.endpoint_card_not_set_up_sub), color = colors.ink2, fontSize = 14.sp)
                }
                EmberButton(
                    stringResource(if (config.baseUrl.isBlank()) StringRes.endpoint_card_set_up else StringRes.endpoint_card_edit),
                    { onOpenSetup?.invoke() ?: run { showSetup = true } },
                    style = EmberButtonStyle.Outline,
                    compact = true,
                    modifier = Modifier.semantics { if (config.baseUrl.isNotBlank()) contentDescription = editLabel },
                )
            }
        }
    }
    if (showSetup) {
        SpeechServerSheet(
            onDismiss = { showSetup = false },
            onSaved = { onChanged() },
            onRemoved = {
                if (selectedVoiceId == ENDPOINT_VOICE_ID) onVoiceSelected(null)
                onChanged()
            },
            settings = settings,
        )
    }
}

/** What the setup sheet offers for the stored server: Remove whenever one is set up, Save never over a server a newer app made. */
internal data class SpeechSheetOffers(val remove: Boolean, val save: Boolean, val newerAppNote: Boolean)

internal fun speechSheetOffers(stored: SpeechEndpointConfig) =
    SpeechSheetOffers(remove = stored.baseUrl.isNotBlank() || stored.fromNewerApp, save = !stored.fromNewerApp, newerAppNote = stored.fromNewerApp)

/** The setup of "Your own speech server": address, model, voice, key, the notice, a connection test. */
@Composable
internal fun SpeechServerSheet(
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onRemoved: () -> Unit,
    settings: SpeechEndpointSettings = koinInject(),
    engine: SpeechEndpointEngine = koinInject(),
) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var voice by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(SpeechServerKind.OPENAI) }
    // What the reader typed in the key field; null until then, so the key shown follows the address (a stored key never goes to another origin).
    var typedKey by remember { mutableStateOf<String?>(null) }
    var stored by remember { mutableStateOf(SpeechEndpointConfig()) }
    var showKey by remember { mutableStateOf(false) }
    var offers by remember { mutableStateOf(speechSheetOffers(SpeechEndpointConfig())) }
    var typedKeyDropped by remember { mutableStateOf(false) }
    var keyLost by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var tried by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<SpeechResult?>(null) }
    LaunchedEffect(settings) {
        val current = settings.current()
        url = current.baseUrl; model = current.model; voice = current.voice; kind = current.kind; stored = current
        offers = speechSheetOffers(current)
        keyLost = current.keyUnreadable
        loaded = true
    }
    val key = speechKeyFor(stored, url, typedKey)
    val keyCleared = key.isEmpty() && (typedKeyDropped || (typedKey == null && stored.apiKey.isNotEmpty()))
    val config = SpeechEndpointConfig(url, model, voice, key, kind = kind)
    val problem = config.problem()
    val title = stringResource(StringRes.endpoint_card_title)
    ReaderSheet(docked = false, onDismiss = onDismiss, footer = null) {
        Column(
            Modifier.fillMaxWidth().imePadding().heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // The same header as Voices: a back arrow and the title (QA-BUG-2319).
            Row(verticalAlignment = Alignment.CenterVertically) {
                ListenSubpageBack(onDismiss)
                Text(title, style = Ember.type.screenTitle, color = Ember.colors.ink, modifier = Modifier.semantics { heading() }.listenPanelTitleFocus())
            }
            // The privacy note first, as a Note card, then three plain fields; the rest sits under Advanced.
            EmberMessageBox(
                message = config.origin?.let { stringResource(StringRes.endpoint_notice, it) } ?: stringResource(StringRes.endpoint_notice_generic),
            )
            val urlProblem = tried && problem in setOf(SpeechConfigProblem.NO_URL, SpeechConfigProblem.BAD_URL, SpeechConfigProblem.INSECURE_URL)
            val keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
            EmberTextField(
                value = url, onValueChange = {
                    val kept = speechTypedKeyAfterAddressChange(typedKey, url, it)
                    if (typedKey != null && kept == null) typedKeyDropped = true
                    typedKey = kept; url = it; tried = false; testResult = null
                }, label = stringResource(StringRes.endpoint_field_url),
                helperText = stringResource(StringRes.endpoint_url_help),
                isError = urlProblem, errorText = problem?.takeIf { urlProblem }?.let { stringResource(speechProblemText(it)) },
                keyboardOptions = keyboard.copy(keyboardType = KeyboardType.Uri),
            )
            val voiceProblem = tried && problem == SpeechConfigProblem.NO_VOICE
            EmberTextField(
                value = voice, onValueChange = { voice = it; tried = false; testResult = null }, label = stringResource(StringRes.endpoint_field_voice),
                helperText = stringResource(if (kind == SpeechServerKind.MIMO) StringRes.endpoint_mimo_voice_help else StringRes.endpoint_voice_help),
                isError = voiceProblem, errorText = if (voiceProblem) stringResource(StringRes.endpoint_problem_no_voice) else null,
                keyboardOptions = keyboard,
            )
            EmberTextField(
                value = key, onValueChange = { typedKey = it; typedKeyDropped = false; testResult = null }, label = stringResource(StringRes.endpoint_field_key),
                helperText = stringResource(if (keyCleared) StringRes.endpoint_key_cleared else StringRes.endpoint_key_help),
                isError = (keyLost && key.isBlank()) || (tried && problem == SpeechConfigProblem.NO_KEY),
                errorText = when {
                    keyLost && key.isBlank() -> stringResource(StringRes.endpoint_problem_key_unreadable)
                    tried && problem == SpeechConfigProblem.NO_KEY -> stringResource(StringRes.endpoint_problem_no_key)
                    else -> null
                },
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = keyboard.copy(keyboardType = KeyboardType.Password),
                trailing = {
                    EmberButton(
                        stringResource(if (showKey) StringRes.ask_key_hide else StringRes.ask_key_show), { showKey = !showKey },
                        style = EmberButtonStyle.Text, compact = true,
                    )
                },
            )
            // Request type and model are for people who know their server: behind one row (QA-BUG-2319).
            val modelProblem = tried && problem == SpeechConfigProblem.NO_MODEL
            var advanced by remember { mutableStateOf(false) }
            val advancedOpen = advanced || modelProblem
            AdvancedRow(advancedOpen) { advanced = !advanced }
            if (advancedOpen) {
                val typeLabel = stringResource(StringRes.endpoint_field_kind)
                Text(typeLabel, color = Ember.colors.ink2, fontSize = 13.sp)
                EmberSegmented(
                    options = SpeechServerKind.entries,
                    selected = kind,
                    label = { stringResource(if (it == SpeechServerKind.MIMO) StringRes.endpoint_kind_mimo else StringRes.endpoint_kind_openai) },
                    onSelect = { picked ->
                        val next = config.withKind(picked)
                        // The address may move to another origin: the typed key follows the same rule as typing the address.
                        val kept = speechTypedKeyAfterAddressChange(typedKey, url, next.baseUrl)
                        if (typedKey != null && kept == null) typedKeyDropped = true
                        typedKey = kept; url = next.baseUrl; model = next.model; voice = next.voice; kind = picked
                        tried = false; testResult = null
                    },
                    enabled = loaded,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = typeLabel },
                )
                EmberTextField(
                    value = model, onValueChange = { model = it; tried = false; testResult = null }, label = stringResource(StringRes.endpoint_field_model),
                    helperText = stringResource(StringRes.endpoint_model_help),
                    isError = modelProblem, errorText = if (modelProblem) stringResource(StringRes.endpoint_problem_no_model) else null,
                    keyboardOptions = keyboard,
                )
            }
            when (val result = testResult) {
                is SpeechResult.Audio -> Text(stringResource(StringRes.endpoint_test_ok), color = Ember.colors.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                is SpeechResult.Failed -> Text(stringResource(speechFailureText(result.failure)), color = Ember.colors.destructive, fontSize = 14.sp)
                null -> Unit
            }
            if (offers.newerAppNote) Text(stringResource(StringRes.endpoint_newer_app_note), color = Ember.colors.ink2, fontSize = 14.sp, lineHeight = 20.sp)
            if (saveFailed) Text(stringResource(StringRes.endpoint_error_save), color = Ember.colors.destructive, fontSize = 13.sp)
            EmberButton(
                stringResource(StringRes.endpoint_save),
                onClick = {
                    tried = true
                    val origin = config.origin
                    if (problem == null && origin != null && !saving) {
                        saving = true
                        scope.launch {
                            try {
                                settings.save(config, keyTyped = typedKey != null)
                                // Saving is where the reader accepts that the book text goes to this origin (scheme, host and port).
                                settings.acceptNotice(origin)
                                onSaved(); onDismiss()
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { saveFailed = true; saving = false }
                        }
                    }
                },
                enabled = loaded && offers.save, loading = saving, modifier = Modifier.fillMaxWidth(),
            )
            EmberButton(
                stringResource(if (testing) StringRes.endpoint_testing else StringRes.endpoint_test),
                onClick = {
                    tried = true
                    if (problem == null && !testing) {
                        testing = true; testResult = null
                        scope.launch {
                            try { testResult = testSpeechServer(engine, config) }
                            catch (cancel: CancellationException) { throw cancel }
                            finally { testing = false }
                        }
                    }
                },
                enabled = loaded && !testing, loading = testing, style = EmberButtonStyle.Outline, modifier = Modifier.fillMaxWidth(),
            )
            if (offers.remove) EmberButton(
                stringResource(StringRes.endpoint_remove),
                onClick = { confirmRemove = true },
                style = EmberButtonStyle.Outline, destructive = true, modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(StringRes.endpoint_sync_note), color = Ember.colors.ink2, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
    if (confirmRemove) RemoveSpeechServerDialog({ confirmRemove = false }) {
        confirmRemove = false
        scope.launch { settings.clear(); onRemoved(); onDismiss() }
    }
}

/** The row that opens the rarely needed fields in place. */
@Composable
private fun AdvancedRow(open: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).expandedState(open).clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(StringRes.endpoint_advanced), color = Ember.colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(StringRes.endpoint_advanced_sub), color = Ember.colors.ink2, fontSize = 14.sp)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = Ember.colors.ink2, modifier = Modifier.rotate(if (open) 90f else 0f))
    }
}

/** Not book text: the connection test sends only this (and the key), and the notice above its button says so. */
internal const val SPEECH_TEST_SENTENCE = "This is a test of your speech server."

/** The connection test: one sample sentence to [config]'s server, any failure reduced to a [SpeechFailure]. */
internal suspend fun testSpeechServer(engine: SpeechEndpointEngine, config: SpeechEndpointConfig): SpeechResult =
    try { engine.speak(config, SPEECH_TEST_SENTENCE, 1f) }
    catch (cancel: CancellationException) { throw cancel }
    catch (_: Exception) { SpeechResult.Failed(SpeechFailure.NETWORK) }

@Composable
internal fun RemoveSpeechServerDialog(onDismiss: () -> Unit, onRemove: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.endpoint_remove_title),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), onClick = onDismiss),
            EmberDialogAction(stringResource(StringRes.endpoint_remove_confirm), EmberDialogActionStyle.Destructive, onClick = onRemove),
        ),
    ) { EmberDialogBody(stringResource(StringRes.endpoint_remove_body)) }
}
