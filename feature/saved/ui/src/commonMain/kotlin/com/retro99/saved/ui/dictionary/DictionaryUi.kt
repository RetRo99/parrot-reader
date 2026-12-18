package com.retro99.saved.ui.dictionary

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberDialogSize
import com.retro99.base.ui.compose.EmberPopover
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.dictionary.*
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.*
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSheetTitle
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints

/** Speaker-button phase in the strip and sheet; mirrors the TTS word state. */
enum class SpeakWordPhase { Idle, Preparing, Speaking }

data class SpeakWordUi(
    val visible: Boolean = false,
    val phase: SpeakWordPhase = SpeakWordPhase.Idle,
    val voiceName: String = "",
    val failure: Boolean = false,
)

/**
 * The "Pronounce" button: a tinted circle left of More (40dp) or beside the headword (44dp).
 * Idle shows a speaker, Preparing a progress ring (a static hourglass on e-ink), Speaking a
 * stop square. A light haptic fires on tap and respects the system touch-feedback setting.
 * TalkBack announces "Preparing" once and nothing when the word starts, since the word itself
 * is the feedback.
 */
@Composable
fun SpeakWordButton(state: SpeakWordUi, onClick: () -> Unit, size: Dp, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val haptics = LocalHapticFeedback.current
    val preparing = state.phase == SpeakWordPhase.Preparing
    val speaking = state.phase == SpeakWordPhase.Speaking
    val label = when {
        speaking -> stringResource(StringRes.dictionary_speak_stop)
        preparing -> stringResource(StringRes.dictionary_speak_preparing)
        else -> stringResource(StringRes.dictionary_pronounce)
    }
    val announcement = if (preparing) stringResource(StringRes.dictionary_speak_announce_preparing) else ""
    Box(Modifier.size(0.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announcement })
    Box(
        modifier
            .size(size)
            .clipFill(if (eink) Color.Transparent else colors.accent.copy(alpha = 0.12f), CircleShape)
            .then(if (eink) Modifier.border(2.dp, colors.ink, CircleShape) else Modifier)
            .clickable(role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val tint = if (eink) colors.ink else colors.accent
        when {
            speaking -> Icon(Icons.Filled.Stop, null, tint = tint, modifier = Modifier.size(size * 0.45f))
            preparing && eink -> Icon(Icons.Outlined.HourglassEmpty, null, tint = tint, modifier = Modifier.size(size * 0.5f))
            preparing -> CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            else -> Icon(Icons.Outlined.VolumeUp, null, tint = tint, modifier = Modifier.size(size * 0.55f))
        }
    }
}

/**
 * The 13sp ink2 line under the definition: the wait explanation ("Preparing <voice>…") or the
 * failure notice. Preparing explains itself after 3 s on Day/Night and at once on e-ink; the
 * failure line is timed by the caller on Day/Night and sticky on e-ink.
 */
@Composable
fun SpeakWordNoticeLine(state: SpeakWordUi, modifier: Modifier = Modifier) {
    val eink = Ember.style.isEink
    var showPreparing by remember(state.phase) {
        mutableStateOf(eink && state.phase == SpeakWordPhase.Preparing)
    }
    LaunchedEffect(state.phase) {
        if (!eink && state.phase == SpeakWordPhase.Preparing) {
            delay(PREPARING_NOTICE_MS)
            showPreparing = true
        }
    }
    val text = when {
        state.failure -> stringResource(StringRes.dictionary_speak_failed)
        showPreparing && state.voiceName.isNotBlank() ->
            stringResource(StringRes.dictionary_speak_preparing_voice, state.voiceName)
        else -> return
    }
    Text(text, color = Ember.colors.ink2, fontSize = 13.sp, modifier = modifier)
}

private const val PREPARING_NOTICE_MS = 3_000L

@Composable
fun DefinitionStrip(
    state: DefinitionState,
    speak: SpeakWordUi = SpeakWordUi(),
    onSpeak: () -> Unit = {},
    onMore: () -> Unit,
    onDownload: () -> Unit,
) {
    val colors = Ember.colors
    Column(Modifier.noSessionReplay().fillMaxWidth()) {
        when (state) {
            is DefinitionState.Found -> Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(state.entry.headword, style = Ember.type.screenTitle.copy(fontSize = 19.sp, lineHeight = 24.sp), color = colors.ink,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Text(state.entry.partOfSpeech, color = colors.ink2, fontSize = 13.sp, fontStyle = FontStyle.Italic)
                    }
                    Text(state.entry.firstSense.gloss, color = colors.ink, fontSize = 14.sp, lineHeight = 20.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (speak.visible) SpeakWordNoticeLine(speak, Modifier.padding(top = 2.dp))
                }
                if (speak.visible) SpeakWordButton(speak, onSpeak, size = 40.dp, modifier = Modifier.padding(end = 8.dp))
                DictionaryPill(stringResource(StringRes.dictionary_more), onMore, Modifier.widthIn(min = 64.dp), accentLabel = true)
            }
            is DefinitionState.NotFound -> Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(StringRes.dictionary_no_definition, state.word), color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(StringRes.dictionary_missing_words), color = colors.ink2, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
            DefinitionState.EnglishOnly -> Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(StringRes.dictionary_english_only), color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(StringRes.dictionary_english_only_help), color = colors.ink2, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
            is DefinitionState.Pack -> Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                Text(if (state.state.downloading) stringResource(StringRes.dictionary_downloading, state.state.percent)
                    else stringResource(StringRes.dictionary_not_downloaded), color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                state.state.error?.let { Text(it, color = colors.error, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
                if (!state.state.downloading) DictionaryPill(
                    if (state.state.error != null) stringResource(StringRes.dictionary_try_again)
                    else stringResource(StringRes.dictionary_download_size, sizeMb(state.state.sizeBytes)),
                    onDownload, Modifier.padding(top = 8.dp), tinted = true)
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(1.dp).background(colors.line))
    }
}

@Composable
fun DictionaryEntrySheet(
    entry: DictionaryEntry,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onHighlight: (() -> Unit)? = null,
    onSave: (() -> Unit)? = null,
    saved: Boolean = false,
    error: String? = null,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    speak: SpeakWordUi = SpeakWordUi(),
    onSpeak: () -> Unit = {},
) {
    var attribution by remember { mutableStateOf(false) }
    val webPointer = LocalWebPointerLayout.current
    BoxWithConstraints {
        val limit = maxHeight * .85f
        EmberBottomSheet(onDismiss) {
            Column(Modifier.noSessionReplay().fillMaxWidth().heightIn(max = limit).padding(horizontal = 24.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.headword, style = Ember.type.screenTitle.copy(fontSize = 28.sp, lineHeight = 34.sp), color = Ember.colors.ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).semantics { heading() })
                        entry.ipa?.takeIf { it.isNotBlank() }?.let {
                            Text("/$it/", color = Ember.colors.ink2, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 120.dp).padding(horizontal = 8.dp))
                        }
                    }
                    if (speak.visible) SpeakWordButton(speak, onSpeak, size = 44.dp, modifier = Modifier.padding(end = 4.dp))
                    if (webPointer) {
                        // The desktop dialog frame already draws its own close button in this corner.
                        Spacer(Modifier.width(48.dp))
                    } else {
                        val closeLabel = stringResource(StringRes.dictionary_close)
                        EmberTooltip(closeLabel) {
                            IconButton(onDismiss, Modifier.size(48.dp)) { Icon(Icons.Outlined.Close, closeLabel, tint = Ember.colors.ink2) }
                        }
                    }
                }
                val copyLabel = stringResource(StringRes.dictionary_copy)
                val highlightLabel = stringResource(StringRes.dictionary_highlight_word)
                val saveLabel = stringResource(if (saved) StringRes.dictionary_saved else StringRes.dictionary_save_word)
                val editLabel = stringResource(StringRes.dictionary_edit_note)
                val removeLabel = stringResource(StringRes.dictionary_remove)
                val labels = listOfNotNull(copyLabel, highlightLabel.takeIf { onHighlight != null }, saveLabel.takeIf { onSave != null },
                    editLabel.takeIf { onEdit != null }, removeLabel.takeIf { onDelete != null })
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp)
                    .semantics { collectionInfo = CollectionInfo(entry.groups.sumOf { it.senses.size }, 1) }) {
                    var rowIndex = 0
                    entry.groups.forEach { group ->
                        Text(group.partOfSpeech, color = Ember.colors.accentText, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            fontStyle = FontStyle.Italic, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp).semantics { heading() })
                        group.senses.forEachIndexed { index, sense ->
                            val semanticIndex = rowIndex++
                            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).semantics(mergeDescendants = true) { collectionItemInfo = CollectionItemInfo(semanticIndex, 1, 0, 1) }) {
                                Text("${index + 1}", color = Ember.colors.ink2, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(26.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(sense.gloss, color = Ember.colors.ink, fontSize = 15.sp, lineHeight = 21.sp)
                                    sense.example?.let { Text(it, color = Ember.colors.ink2, fontSize = 15.sp, lineHeight = 21.sp, fontStyle = FontStyle.Italic,
                                        modifier = Modifier.padding(top = 2.dp)) }
                                }
                            }
                        }
                    }
                }
                // Equal pills on as few lines as keep every label whole (five at once is too many for a phone).
                com.retro99.saved.ui.EqualWidthFlowRow(labels, Ember.type.label.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), 52.dp, Modifier.padding(top = 8.dp, bottom = 8.dp)) {
                    DictionaryPill(copyLabel, onCopy, Modifier.weight(1f))
                    onHighlight?.let { DictionaryPill(highlightLabel, it, Modifier.weight(1f)) }
                    onSave?.let { DictionaryPill(saveLabel, it, Modifier.weight(1f), tinted = true, enabled = !saved) }
                    onEdit?.let { DictionaryPill(editLabel, it, Modifier.weight(1f)) }
                    onDelete?.let { DictionaryPill(removeLabel, it, Modifier.weight(1f), destructive = true) }
                }
                if (speak.visible) SpeakWordNoticeLine(speak, Modifier.padding(top = 8.dp))
                error?.let { Text(it, color = Ember.colors.error, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
                Box {
                    // A 60dp row, not a 13sp line (QA-BUG-2341).
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button) { attribution = true },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(StringRes.dictionary_about), color = Ember.colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(StringRes.dictionary_about_help), color = Ember.colors.ink2, fontSize = 14.sp)
                        }
                        EmberChevron()
                    }
                    if (attribution && webPointer) {
                        EmberPopover(onDismiss = { attribution = false }, title = stringResource(StringRes.dictionary_source)) { AttributionText() }
                    }
                }
                // The one main action of the sheet.
                EmberButton(stringResource(StringRes.dictionary_done), onDismiss, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp))
            }
        }
    }
    if (attribution && !webPointer) DictionaryAttributionSheet { attribution = false }
}

/** The dictionary's compact Ember button: a soft fill when [tinted], else an outline; [destructive] for a removal. */
@Composable
fun DictionaryPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tinted: Boolean = false, enabled: Boolean = true, accentLabel: Boolean = false, selected: Boolean? = null, check: Boolean = false, destructive: Boolean = false) {
    EmberButton(text, onClick,
        modifier.semantics { if (!enabled) liveRegion = LiveRegionMode.Polite; if (selected != null) { role = Role.RadioButton; this.selected = selected } },
        style = if (tinted) EmberButtonStyle.Soft else EmberButtonStyle.Outline, enabled = enabled, destructive = destructive, compact = true,
        icon = if (check) Icons.Default.Check else null,
        contentColor = if (accentLabel && enabled) Ember.colors.accentText else null)
}

@Composable
internal fun DictionaryCheckPill(state: DictionaryPackState, onCheck: () -> Unit) = DictionaryPill(
    stringResource(when { state.checking -> StringRes.dictionary_checking; state.upToDate -> StringRes.dictionary_up_to_date; else -> StringRes.dictionary_check_updates }),
    onCheck, enabled = !state.checking && !state.upToDate, check = state.upToDate)

/** The card's pills: natural width, wrapping onto a new line rather than squeezing at large text. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun DictionaryPackCardRow(state: DictionaryPackState, onDownload: () -> Unit, onRemove: () -> Unit, onCheck: () -> Unit, canCheck: Boolean) {
    if (state.downloading) return
    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.installed || state.updateAvailable) DictionaryPill(
            if (state.error != null) stringResource(StringRes.dictionary_try_again)
            else stringResource(if (state.updateAvailable) StringRes.dictionary_update_size else StringRes.dictionary_download_size,
                sizeMb(if (state.updateAvailable) state.updateSizeBytes else state.sizeBytes)),
            onDownload, tinted = true)
        if (state.installed) {
            if (!state.bundled) DictionaryPill(stringResource(StringRes.dictionary_remove_update), onRemove)
            if (canCheck) DictionaryCheckPill(state, onCheck)
        }
    }
}

@Composable
fun DictionaryPackCard(service: DictionaryService = koinInject()) {
    val state by service.state.collectAsState()
    var confirmRemove by remember { mutableStateOf(false) }
    // "Up to date" lasts while the page is open: the service outlives it.
    DisposableEffect(service) { service.pageOpened(); onDispose { service.pageClosed() } }
    // No vertical padding: Reader settings' Text tab spaces it as its other groups.
    // No side padding either: the Text tab gives it its own inset, as its other groups.
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(StringRes.dictionary_title), style = Ember.type.cardTitle, color = Ember.colors.ink, modifier = Modifier.semantics { heading() })
        Text(when {
            state.downloading -> stringResource(StringRes.dictionary_downloading, state.percent)
            state.bundled -> stringResource(StringRes.dictionary_bundled, sizeMb(state.sizeBytes))
            state.installed -> stringResource(if (isWebPlatform()) StringRes.dictionary_installed_web else StringRes.dictionary_installed, sizeMb(state.sizeBytes))
            else -> stringResource(StringRes.dictionary_not_downloaded_short)
        }, color = Ember.colors.ink2, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        Text(stringResource(StringRes.dictionary_offline_help), color = Ember.colors.ink2, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
        state.error?.let { Text(it, color = Ember.colors.error, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
        DictionaryPackCardRow(state, service::download, { confirmRemove = true }, service::checkForUpdates, service.canCheckForUpdates)
    }
    if (confirmRemove) DictionaryRemoveUpdateSheet({ confirmRemove = false }, { service.remove(); confirmRemove = false })
}

@Composable
internal fun DictionaryAttributionSheet(onDismiss: () -> Unit) {
    BoxWithConstraints {
        val limit = maxHeight * .70f
        EmberBottomSheet(onDismiss) {
            Column(Modifier.heightIn(max = limit).padding(horizontal = 24.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    EmberSheetTitle(stringResource(StringRes.dictionary_source))
                    AttributionText()
                }
                EmberButton(stringResource(StringRes.dictionary_done), onDismiss, Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp))
            }
        }
    }
}

@Composable
private fun AttributionText() {
    var notices by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) {
        notices = licenceParagraphs(
            resources.translations.Res.readBytes("files/dictionary/LICENSE.md").decodeToString() + "\n\n" +
                resources.translations.Res.readBytes("files/dictionary/WNDB_License.txt").decodeToString(),
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(StringRes.dictionary_attribution_changes), color = Ember.colors.ink2, fontSize = 14.sp, lineHeight = 21.sp)
        notices.forEach { Text(it, color = Ember.colors.ink, fontSize = 13.sp, lineHeight = 19.sp) }
    }
}

fun sizeMb(bytes: Long): String = ((bytes + 999_999) / 1_000_000).toString()

@Composable
internal fun DictionaryRemoveUpdateSheet(onDismiss: () -> Unit, onRemove: () -> Unit) {
    EmberBottomSheet(onDismiss, dialogSize = EmberDialogSize.S) {
        Column(Modifier.padding(24.dp)) {
            Text(stringResource(StringRes.dictionary_remove_update_title), style = Ember.type.screenTitle, color = Ember.colors.ink)
            Text(stringResource(StringRes.dictionary_remove_update_help), color = Ember.colors.ink2, modifier = Modifier.padding(vertical = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DictionaryPill(stringResource(StringRes.dictionary_cancel), onDismiss)
                DictionaryPill(stringResource(StringRes.dictionary_remove_confirm), onRemove)
            }
        }
    }
}
