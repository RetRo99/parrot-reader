package com.retro99.onboarding.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCheckboxRow
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberSheetTitle
import com.retro99.base.ui.compose.EmberStepper
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.emberSheetPadding
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.SetupVoice
import com.retro99.onboarding.domain.StarterBook
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.VoiceEngine
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoiceSource
import com.retro99.onboarding.domain.VoiceStatus
import com.retro99.onboarding.domain.speedText
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.general_close
import resources.translations.onboarding_voice_all
import resources.translations.onboarding_voice_all_copy
import resources.translations.onboarding_voice_done
import resources.translations.onboarding_voice_download_now
import resources.translations.onboarding_voice_faster
import resources.translations.onboarding_voice_intro
import resources.translations.onboarding_voice_mobile_copy
import resources.translations.onboarding_voice_mobile_now
import resources.translations.onboarding_voice_mobile_title
import resources.translations.onboarding_voice_mobile_wait
import resources.translations.onboarding_voice_on_phone
import resources.translations.onboarding_voice_policy
import resources.translations.onboarding_voice_policy_unknown
import resources.translations.onboarding_voice_size
import resources.translations.onboarding_voice_slower
import resources.translations.onboarding_voice_speed
import resources.translations.onboarding_voice_speed_value
import resources.translations.onboarding_voice_status_done
import resources.translations.onboarding_voice_status_downloading
import resources.translations.onboarding_voice_status_downloading_unknown
import resources.translations.onboarding_voice_status_failed
import resources.translations.onboarding_voice_status_idle
import resources.translations.onboarding_voice_status_idle_unknown
import resources.translations.onboarding_voice_status_mobile
import resources.translations.onboarding_voice_status_mobile_unknown
import resources.translations.onboarding_voice_terms_title
import resources.translations.onboarding_voice_title
import resources.translations.onboarding_voices_label
import resources.translations.reader_tts_model_license_loading
import resources.translations.reader_tts_model_license_title
import resources.translations.reader_voices_terms_accept
import resources.translations.reader_voices_terms_bullet_ai
import resources.translations.reader_voices_terms_bullet_device
import resources.translations.reader_voices_terms_bullet_use
import resources.translations.reader_voices_terms_checkbox
import resources.translations.reader_voices_terms_not_now
import resources.translations.reader_voices_terms_read_full
import resources.translations.reader_voices_terms_sheet_intro
import resources.translations.reader_voices_terms_sheet_intro_no_size

/** The section 8 copy for a status. */
@Composable
fun voiceStatusText(status: VoiceStatus): String = when (status) {
    is VoiceStatus.Idle -> status.totalMb?.let { stringResource(StringRes.onboarding_voice_status_idle, it) }
        ?: stringResource(StringRes.onboarding_voice_status_idle_unknown)
    is VoiceStatus.Downloading -> status.totalMb?.let { stringResource(StringRes.onboarding_voice_status_downloading, status.voice.displayName, status.doneMb, it) }
        ?: stringResource(StringRes.onboarding_voice_status_downloading_unknown, status.voice.displayName, status.doneMb)
    is VoiceStatus.MobileData -> status.totalMb?.let { stringResource(StringRes.onboarding_voice_status_mobile, status.voice.displayName, it) }
        ?: stringResource(StringRes.onboarding_voice_status_mobile_unknown, status.voice.displayName)
    is VoiceStatus.Done -> stringResource(StringRes.onboarding_voice_status_done, status.voice.displayName)
    is VoiceStatus.Failed -> stringResource(StringRes.onboarding_voice_status_failed, status.voice.displayName)
}

/**
 * The status as a polite live region that is live only for a moment after the kind of status changed (idle, downloading,
 * mobile data, done, failed), so the megabyte count ticking up is never announced (spec 8 and 12). Not live when it opens.
 */
@Composable
fun VoiceStatusLine(status: VoiceStatus, modifier: Modifier = Modifier, text: String = voiceStatusText(status)) {
    val opening = remember { status::class }
    val window = remember(status::class) { mutableStateOf(true) }
    LaunchedEffect(window) {
        delay(1_500)
        window.value = false
    }
    val live = window.value && status::class != opening
    val color = if (status is VoiceStatus.Done) Ember.colors.success else Ember.colors.ink2
    Text(
        text, color = color,
        style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
        modifier = modifier.testTag("voice-status").semantics { if (live) liveRegion = LiveRegionMode.Polite },
    )
}

/** The line under the main button: what pressing "Use" does to the phone (nothing to download once the pack is on it). */
@Composable
fun voiceNote(voice: VoiceId, hooks: VoiceHooks): String {
    if (hooks.installed(voice.engine)) return stringResource(StringRes.onboarding_voice_on_phone)
    return hooks.sizeMb(voice.engine)?.takeIf { it > 0 }?.let { stringResource(StringRes.onboarding_voice_policy, it) }
        ?: stringResource(StringRes.onboarding_voice_policy_unknown)
}

/**
 * The voice step: the sample passage is the hero, read by the picked voice; under it the three voices and the speed. Picking a voice only
 * selects it and plays its sample; nothing downloads until the main button ("Use ...") is pressed.
 */
@Composable
fun VoiceStep(
    state: OnboardingState,
    hooks: VoiceHooks,
    onSpeed: (Float) -> Unit,
    onSamplePlayed: (VoiceId) -> Unit,
    book: StarterBook,
    isDebug: Boolean,
    readAlongPlayer: ListenPlayer = rememberListenPlayer(),
) {
    var allVoices by rememberSaveable { mutableStateOf(false) }
    var speedSheet by rememberSaveable { mutableStateOf(false) }
    // Tapping the card that is already selected plays or pauses its sample (a changed voice plays by itself).
    var sampleTaps by remember { mutableIntStateOf(0) }
    val choices = hooks.choices
    StepZones(
        previewMin = voicePreviewMin(), // the sample is the point of this step: four whole lines at large text; a short phone scrolls the page rather than squeeze it to a sliver
        top = {
            StepTitle(stringResource(StringRes.onboarding_voice_title), StepId.Voice, compact = isLargeText() && isShortScreen())
            if (!isLargeText() && !isShortScreen()) BodyLine(stringResource(StringRes.onboarding_voice_intro))
        },
        preview = { ReadAlong(book, state.voice, state.speed, isDebug, onSpeed = { speedSheet = true }, player = readAlongPlayer, onPlayed = onSamplePlayed, playTaps = sampleTaps, modifier = Modifier.fillMaxSize()) },
        controls = {
            Column(verticalArrangement = Arrangement.spacedBy(if (isLargeText() && isShortScreen()) 4.dp else 8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    SmallLabel(stringResource(StringRes.onboarding_voices_label).uppercase(), bold = true)
                    EmberButton(stringResource(StringRes.onboarding_voice_all), { allVoices = true }, Modifier.testTag("voice-all"), style = EmberButtonStyle.Text, compact = true)
                }
                if (choices != null) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VoiceTile(choices.recommended, state.voice, hooks, tag = "voice-recommended", source = VoiceSource.Recommended, onSelectedTap = { sampleTaps++ }, modifier = Modifier.weight(1f).fillMaxHeight())
                        choices.shortlist.forEachIndexed { index, voice ->
                            VoiceTile(voice, state.voice, hooks, tag = "voice-shortlist-$index", source = VoiceSource.Shortlist, onSelectedTap = { sampleTaps++ }, modifier = Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }
        },
    )
    if (allVoices) {
        EmberBottomSheet(onDismiss = { allVoices = false }) {
            AllVoicesSheetContent(hooks.voices, state.voice, hooks.sizeMb, hooks.installed, onPick = { voice -> allVoices = false; if (voice == state.voice) sampleTaps++ else hooks.flow.pick(voice, VoiceSource.All) })
        }
    }
    if (speedSheet) {
        EmberBottomSheet(onDismiss = { speedSheet = false }) {
            Column(Modifier.emberSheetPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EmberSheetTitle(stringResource(StringRes.onboarding_voice_speed))
                EmberStepper(
                    inline = true, modifier = Modifier.fillMaxWidth().testTag("speed-row"),
                    label = stringResource(StringRes.onboarding_voice_speed),
                    value = stringResource(StringRes.onboarding_voice_speed_value, speedText(state.speed)),
                    canDecrease = canStepSpeed(state.speed, -1),
                    canIncrease = canStepSpeed(state.speed, +1),
                    onDecrease = { onSpeed(stepSpeed(state.speed, -1)) },
                    onIncrease = { onSpeed(stepSpeed(state.speed, +1)) },
                    decreaseLabel = stringResource(StringRes.onboarding_voice_slower),
                    increaseLabel = stringResource(StringRes.onboarding_voice_faster),
                )
                EmberButton(stringResource(StringRes.onboarding_voice_done), { speedSheet = false }, Modifier.fillMaxWidth().testTag("speed-done"))
            }
        }
    }
}

/**
 * The least height the read-along gets. Large text: four whole lines of the passage (25 sp each, scaled by the text size) plus what the card
 * keeps around them (the sentence and passage padding, the toolbar and its rule, and the book line unless the phone is short), so the fourth
 * line is never cut by the play row (QA-BUG-2870). Otherwise 120 dp.
 */
@Composable
internal fun voicePreviewMin(): androidx.compose.ui.unit.Dp {
    if (!isLargeText()) return 120.dp
    val lines = with(LocalDensity.current) { (4 * 25.sp.toPx()).toDp() }
    return lines + 8.dp + 8.dp + 48.dp + 2.dp + if (isShortScreen()) 0.dp else 44.dp
}

/** What the voice's card says under its name: accent and gender always, then "On this phone" when its pack is installed, else the size it would download. */
@Composable
private fun voiceMeta(voice: SetupVoice, sizeMb: Int?, installed: Boolean): String {
    val extra = if (installed) stringResource(StringRes.onboarding_voice_on_phone) else sizeMb?.takeIf { it > 0 }?.let { stringResource(StringRes.onboarding_voice_size, it) }
    return if (extra == null) voice.details else "${voice.details} · $extra"
}

/** One of the voices under the sample: name and check, accent and gender, then the size or "On this phone". Picking it plays on in the sample. */
@Composable
private fun VoiceTile(voice: SetupVoice, selected: VoiceId, hooks: VoiceHooks, tag: String, source: VoiceSource, onSelectedTap: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(16.dp)
    val isSelected = voice.id == selected
    val border = if (isSelected) colors.accent else if (Ember.style.isEink) colors.line else colors.chipBorder
    // Large text leaves a three-across card no room for the ring: the selected card shows a thick outline (a shape, not colour alone) and the ring is left out.
    val large = isLargeText()
    val width = if (large) (if (isSelected) 3.dp else 1.dp) else if (isSelected || Ember.style.isEink) 2.dp else 1.dp
    val installed = hooks.installed(voice.engine)
    Column(
        modifier.heightIn(min = if (large) 48.dp else 56.dp).testTag(tag).clip(shape)
            .background(if (isSelected) colors.surfaceSelected else colors.surface, shape)
            .border(width, border, shape)
            .emberFocusRing(shape)
            .selectable(isSelected, interactionSource = null, indication = emberIndication(), role = Role.RadioButton) { if (isSelected) onSelectedTap() else hooks.flow.pick(voice.id, source) }
            .then(if (large) Modifier.semantics(mergeDescendants = true) { contentDescription = "${voice.name}, ${voice.details}" } else Modifier)
            .padding(if (large) 8.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Large text leaves a three-across tile too narrow for the size ("145 MB" would wrap) and the ring: name and accent only, and the size is
        // left to the line under the button, which names it for the picked voice.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(voice.name, color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, modifier = Modifier.weight(1f))
            if (!large) CheckRing(isSelected)
        }
        // At large text the accent line goes (the tile is too narrow and the step too short for it); a screen reader still hears it.
        if (!large) Text(voice.details, color = colors.ink2, fontSize = 13.sp, lineHeight = 17.sp)
        val extra = if (installed) stringResource(StringRes.onboarding_voice_on_phone) else hooks.sizeMb(voice.engine)?.takeIf { it > 0 }?.let { stringResource(StringRes.onboarding_voice_size, it) }
        if (!large) extra?.let { Text(it, color = colors.ink2, fontSize = 13.sp) }
    }
}

/**
 * Every voice that speaks the book's language, one row each: name and one plain line (accent, gender, size or "On this phone"). Picking one
 * closes the sheet and plays the same passage in the sample. Apart from its window so a test can check it.
 */
@Composable
internal fun AllVoicesSheetContent(
    voices: List<SetupVoice>, selected: VoiceId, sizeMb: (VoiceEngine) -> Int?, installed: (VoiceEngine) -> Boolean, onPick: (VoiceId) -> Unit,
) {
    Column(Modifier.emberSheetPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EmberSheetTitle(stringResource(StringRes.onboarding_voice_all))
        Text(stringResource(StringRes.onboarding_voice_all_copy), color = Ember.colors.ink2, fontSize = 15.sp)
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()).selectableGroup().testTag("all-voices-rows")) {
            voices.forEach { voice ->
                val isSelected = voice.id == selected
                Row(Modifier.fillMaxWidth().testTag("all-voice-row")) {
                    Column(
                        Modifier.weight(1f).heightIn(min = 56.dp).testTag("all-voice-${voice.id.readerId}")
                            .selectable(isSelected, interactionSource = null, indication = emberIndication(), role = Role.RadioButton) { onPick(voice.id) }
                            .padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(voice.name, color = if (isSelected) Ember.colors.accent else Ember.colors.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                        Text(voiceMeta(voice, sizeMb(voice.engine), installed(voice.engine)), color = Ember.colors.ink2, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/** "Use" on mobile data for a pack that is not on the phone: download now or wait for Wi-Fi. Dismissing leaves the step as it was. */
@Composable
internal fun MobileDataSheet(voice: VoiceId, sizeMb: Int?, onNow: () -> Unit, onWait: () -> Unit, onDismiss: () -> Unit) {
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.emberSheetPadding().padding(bottom = 16.dp).testTag("voice-mobile-sheet"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberSheetTitle(stringResource(StringRes.onboarding_voice_mobile_title))
            Text(stringResource(StringRes.onboarding_voice_mobile_copy, voice.displayName), color = Ember.colors.ink2, fontSize = 15.sp)
            EmberButton(
                sizeMb?.takeIf { it > 0 }?.let { stringResource(StringRes.onboarding_voice_mobile_now, it) } ?: stringResource(StringRes.onboarding_voice_download_now),
                onNow, Modifier.fillMaxWidth().testTag("voice-download-now"),
            )
            EmberButton(stringResource(StringRes.onboarding_voice_mobile_wait), onWait, Modifier.fillMaxWidth().testTag("voice-wait-wifi"), style = EmberButtonStyle.Outline)
        }
    }
}

/** The model's terms before a voice that needs them downloads: the short summary, the licence on request, a tick, Not now or Accept. */
@Composable
internal fun VoiceTermsContent(sizeMb: Int?, onViewLicense: () -> Unit, onAccept: () -> Unit, onDecline: () -> Unit) {
    val colors = Ember.colors
    var accepted by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.emberSheetPadding().padding(bottom = 16.dp).testTag("voice-terms"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EmberSheetTitle(stringResource(StringRes.onboarding_voice_terms_title))
        Text(
            if (sizeMb != null && sizeMb > 0) stringResource(StringRes.reader_voices_terms_sheet_intro, sizeMb) else stringResource(StringRes.reader_voices_terms_sheet_intro_no_size),
            color = colors.ink2, fontSize = 15.sp,
        )
        listOf(StringRes.reader_voices_terms_bullet_ai, StringRes.reader_voices_terms_bullet_device, StringRes.reader_voices_terms_bullet_use).forEach { bullet ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("•", color = colors.ink, fontSize = 15.sp)
                Text(stringResource(bullet), color = colors.ink, fontSize = 15.sp)
            }
        }
        EmberButton(stringResource(StringRes.reader_voices_terms_read_full), onViewLicense, style = EmberButtonStyle.Text, compact = true)
        EmberCheckboxRow(
            title = stringResource(StringRes.reader_voices_terms_checkbox),
            state = if (accepted) ToggleableState.On else ToggleableState.Off,
            onClick = { accepted = !accepted },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberButton(stringResource(StringRes.reader_voices_terms_not_now), onDecline, style = EmberButtonStyle.Outline, compact = true)
            EmberButton(stringResource(StringRes.reader_voices_terms_accept), onAccept, Modifier.weight(1f), enabled = accepted, compact = true)
        }
    }
}

/** The terms sheet over the voice step, with the full licence text one tap away. */
@Composable
internal fun VoiceTermsSheet(sizeMb: Int?, onAccept: () -> Unit, onDecline: () -> Unit) {
    var license by remember { mutableStateOf<String?>(null) }
    var showLicense by remember { mutableStateOf(false) }
    LaunchedEffect(showLicense) {
        if (showLicense && license == null) license = runCatching { Res.readBytes("files/supertonic_openrail_m_license.txt").decodeToString() }.getOrDefault("")
    }
    EmberBottomSheet(onDismiss = onDecline) {
        VoiceTermsContent(sizeMb, onViewLicense = { showLicense = true }, onAccept = onAccept, onDecline = onDecline)
    }
    if (showLicense) {
        EmberDialog(
            onDismissRequest = { showLicense = false },
            title = stringResource(StringRes.reader_tts_model_license_title),
            actions = listOf(EmberDialogAction(stringResource(StringRes.general_close), EmberDialogActionStyle.Neutral) { showLicense = false }),
            content = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        license.orEmpty().ifBlank { stringResource(StringRes.reader_tts_model_license_loading) },
                        style = Ember.type.meta.copy(fontSize = 13.sp), color = Ember.colors.ink2,
                    )
                }
            },
        )
    }
}
