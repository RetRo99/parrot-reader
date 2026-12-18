package com.retro99.reader.ui.reader

import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.reader.domain.cast.CAST_MODE
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSwitch
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.reader.domain.cast.listed
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.clipFill
import com.retro99.reader.domain.cast.CastQuoteHit
import com.retro99.reader.domain.cast.CastRosterEntry
import com.retro99.reader.ui.tts.CastStatus
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_tts_preview_default
import resources.translations.general_close
import resources.translations.general_back
import resources.translations.cast_quoted
import resources.translations.cast_voices_title
import resources.translations.cast_voices_intro
import resources.translations.cast_voices_empty_hint
import resources.translations.cast_voices_button
import resources.translations.cast_voice_pick_label
import resources.translations.cast_voice_lines
import resources.translations.cast_voice_automatic_caption
import resources.translations.cast_voice_automatic
import resources.translations.cast_this_is_title
import resources.translations.cast_this_is_none_caption
import resources.translations.cast_this_is_none
import resources.translations.cast_this_is_no_quote
import resources.translations.cast_this_is_new_name
import resources.translations.cast_this_is_new
import resources.translations.cast_this_is_add
import resources.translations.cast_switch_description
import resources.translations.cast_switch
import resources.translations.cast_status_working
import resources.translations.cast_status_starting
import resources.translations.cast_status_ready
import resources.translations.cast_status_none
import resources.translations.cast_status_no_voices
import resources.translations.cast_status_failed
import resources.translations.cast_retry

/** The Listen sheet's Cast row: null hides it (the web, where the voice is the browser's). */
internal data class CastRowUi(val status: CastStatus)

internal data class CastRowActions(val onToggle: () -> Unit, val onVoices: () -> Unit, val onRetry: () -> Unit)

/** The switch, one line of what Cast is doing, and the button to the voices. */
@Composable
internal fun CastRow(ui: CastRowUi, actions: CastRowActions) {
    val colors = Ember.colors
    val on = ui.status !is CastStatus.Off
    Column(Modifier.fillMaxWidth()) {
        // The same row as "Fade out at sleep timer end" above it, so the text and its spacing match.
        EmberSwitchRow(
            title = stringResource(StringRes.cast_switch),
            subtitle = stringResource(StringRes.cast_switch_description),
            checked = on,
            onCheckedChange = { actions.onToggle() },
        )
        val line = castStatusLine(ui.status)
        if (line != null) {
            Text(line, color = colors.ink2, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        (ui.status as? CastStatus.Working)?.takeIf { it.total > 0 }?.let { working ->
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { working.done.toFloat() / working.total },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                color = colors.accent,
                trackColor = colors.line,
            )
        }
        when (ui.status) {
            is CastStatus.Ready -> if (ui.status.characters > 0) EmberButton(
                stringResource(StringRes.cast_voices_button), actions.onVoices,
                Modifier.padding(top = 4.dp), style = EmberButtonStyle.Text,
            )
            CastStatus.Failed -> EmberButton(
                stringResource(StringRes.cast_retry), actions.onRetry,
                Modifier.padding(top = 4.dp), style = EmberButtonStyle.Text,
            )
            else -> Unit
        }
    }
}

@Composable
private fun castStatusLine(status: CastStatus): String? = when (status) {
    CastStatus.Off -> null
    is CastStatus.Working -> if (status.total > 0) stringResource(StringRes.cast_status_working, status.done, status.total) else stringResource(StringRes.cast_status_starting)
    is CastStatus.Ready -> if (status.characters == 0) stringResource(StringRes.cast_status_none) else stringResource(StringRes.cast_status_ready, status.characters)
    CastStatus.NoVoices -> stringResource(StringRes.cast_status_no_voices)
    CastStatus.Failed -> stringResource(StringRes.cast_status_failed)
}

/** The people Cast found, each with a voice to pick (a person with no quote of their own is not listed). */
@Composable
internal fun CastVoicesSheet(
    status: CastStatus,
    roster: List<CastRosterEntry>,
    voices: List<TtsVoice>,
    /** Every voice of the phone: a voice is named by its number among them, as in the Voices sheet, not by its id. */
    allVoices: List<TtsVoice>,
    previewingVoiceKey: String?,
    isPreviewPlaying: Boolean,
    isEink: Boolean,
    onPick: (characterId: Long, voiceId: String?) -> Unit,
    onPreview: (voiceId: String?, text: String) -> Unit,
    onStopPreview: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = Ember.colors
    val people = remember(roster) { roster.listed() }
    val previewText = stringResource(StringRes.reader_tts_preview_default)
    var open by remember { mutableStateOf<Long?>(null) }
    ReaderSheet(docked = false, onDismiss = onClose, footer = null) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.94f).navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(StringRes.general_back), tint = colors.ink)
                    }
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(stringResource(StringRes.cast_voices_title), Modifier.semantics { heading() }, style = Ember.type.screenTitle.copy(fontSize = 26.sp), color = colors.ink)
                        if (status !is CastStatus.Ready || status.characters != 0) {
                            castStatusLine(status)?.let { Text(it, color = colors.ink2, fontSize = 13.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                        }
                    }
                    LocalReaderPanelPin.current?.invoke()
                }
                if (people.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                        Text(stringResource(StringRes.cast_status_none), color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(StringRes.cast_voices_empty_hint), color = colors.ink2, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().selectableGroup(),
                        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "intro") { Text(stringResource(StringRes.cast_voices_intro), color = colors.ink2, fontSize = 14.sp) }
                        items(people, key = { it.character.id }) { entry ->
                            CastPersonCard(
                                entry = entry, voices = voices, allVoices = allVoices, expanded = open == entry.character.id,
                                previewingVoiceKey = previewingVoiceKey, isPreviewPlaying = isPreviewPlaying, isEink = isEink, previewText = previewText,
                                onToggle = { open = if (open == entry.character.id) null else entry.character.id },
                                onPick = { voiceId -> onPick(entry.character.id, voiceId) },
                                onPreview = onPreview, onStopPreview = onStopPreview,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CastPersonCard(
    entry: CastRosterEntry,
    voices: List<TtsVoice>,
    allVoices: List<TtsVoice>,
    expanded: Boolean,
    previewingVoiceKey: String?,
    isPreviewPlaying: Boolean,
    isEink: Boolean,
    previewText: String,
    onToggle: () -> Unit,
    onPick: (String?) -> Unit,
    onPreview: (String?, String) -> Unit,
    onStopPreview: () -> Unit,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(20.dp)
    val automatic = stringResource(StringRes.cast_voice_automatic)
    val current = entry.voiceId?.let { id -> voices.firstOrNull { it.id == id }?.inUseLabel(allVoices) } ?: automatic
    val label = stringResource(StringRes.cast_voice_pick_label, entry.character.name, current)
    Column(Modifier.fillMaxWidth().clipFill(colors.surface, shape).border(if (isEink) 2.dp else 1.dp, if (isEink) colors.ink else colors.line, shape)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) { contentDescription = label },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(entry.character.name, color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(StringRes.cast_voice_lines, entry.quotes) + " · " + current,
                    color = colors.ink2, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (expanded) {
            val locked = entry.character.voiceLocked
            VoiceRow(
                title = automatic, caption = stringResource(StringRes.cast_voice_automatic_caption), selected = !locked, available = true, isEink = isEink,
                isPreviewing = false, isPreviewPlaying = false, onSelect = { onPick(null) }, onPreview = {}, onStopPreview = {},
                hasPreview = false,
            )
            voices.forEach { voice ->
                VoiceRow(
                    title = voice.inUseLabel(allVoices), caption = null, selected = locked && entry.character.voiceId == voice.id, available = true, isEink = isEink,
                    isPreviewing = previewingVoiceKey == voice.id, isPreviewPlaying = isPreviewPlaying,
                    onSelect = { onPick(voice.id) }, onPreview = { onPreview(voice.id, previewText) }, onStopPreview = onStopPreview,
                )
            }
        }
    }
}

/** "This is...": who says the selected line. */
@Composable
internal fun CastThisIsSheet(
    state: CastThisIs,
    roster: List<CastRosterEntry>,
    isEink: Boolean,
    onChoose: (characterId: Long?, newName: String?) -> Unit,
    onClose: () -> Unit,
) {
    val colors = Ember.colors
    val listedPeople = remember(roster) { roster.listed() }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    ReaderSheet(docked = false, onDismiss = onClose, footer = null) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.94f).navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(StringRes.cast_this_is_title), Modifier.weight(1f).semantics { heading() }, style = Ember.type.screenTitle.copy(fontSize = 26.sp), color = colors.ink)
                    LocalReaderPanelPin.current?.invoke()
                    IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Close, stringResource(StringRes.general_close), tint = colors.ink) }
                }
                when (state) {
                    CastThisIs.NoQuote -> Text(stringResource(StringRes.cast_this_is_no_quote), color = colors.ink2, fontSize = 15.sp, modifier = Modifier.padding(24.dp))
                    is CastThisIs.Pick -> LazyColumn(
                        Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp, top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        item(key = "quote") {
                            Text(stringResource(StringRes.cast_quoted, state.hit.text.trim().trim('“', '”', '„', '«', '»', '"').trim()), color = colors.ink2, fontSize = 14.sp, fontStyle = FontStyle.Italic, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.noSessionReplay().padding(bottom = 8.dp))
                        }
                        items(listedPeople, key = { it.character.id }) { entry ->
                            ThisIsRow(entry.character.name, stringResource(StringRes.cast_voice_lines, entry.quotes), entry.character.id == state.hit.characterId) { onChoose(entry.character.id, null) }
                        }
                        item(key = "new") {
                            if (!naming) {
                                ThisIsRow(stringResource(StringRes.cast_this_is_new), null, false) { naming = true }
                            } else {
                                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    EmberTextField(name, { name = it }, stringResource(StringRes.cast_this_is_new_name), Modifier.weight(1f))
                                    EmberButton(stringResource(StringRes.cast_this_is_add), { onChoose(null, name) }, enabled = name.isNotBlank(), compact = true)
                                }
                            }
                        }
                        item(key = "none") {
                            ThisIsRow(stringResource(StringRes.cast_this_is_none), stringResource(StringRes.cast_this_is_none_caption), state.hit.characterId == null && state.hit.byUser) { onChoose(null, null) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThisIsRow(title: String, caption: String?, current: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(if (current) colors.navActive.copy(alpha = 0.5f) else colors.surface)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (caption != null) Text(caption, color = if (current && Ember.style.isEink) colors.ink else colors.ink2, fontSize = 13.sp)
        }
    }
}

/** The Listen sheet's Cast row: none on the web, and none while [castMode] ([CAST_MODE]) is off. */
internal fun castRow(status: CastStatus, isWeb: Boolean, castMode: Boolean = CAST_MODE): CastRowUi? =
    CastRowUi(status).takeIf { castMode && !isWeb }
