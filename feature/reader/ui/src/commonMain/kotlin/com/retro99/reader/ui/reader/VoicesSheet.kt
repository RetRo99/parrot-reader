package com.retro99.reader.ui.reader

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import com.retro99.base.ui.compose.LocalWebPointerLayout
import resources.translations.reader_voices_natural_artur
import resources.translations.reader_tts_artur_license_title
import resources.translations.reader_tts_artur_license_text
import resources.translations.general_close
import resources.translations.reader_tts_read_aloud
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import com.retro99.base.ui.compose.EmberDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.emberDialogKeyFact
import com.retro99.reader.ui.navigator.TTS_SYSTEM_VOICE_KEY
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.translations.StringRes
import resources.translations.reader_own_voice_licence_text
import resources.translations.reader_own_voice_licence_title
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.general_back
import resources.translations.general_cancel
import resources.translations.reader_tts_preview_default
import resources.translations.reader_tts_system_voice
import resources.translations.reader_voices_default_group
import resources.translations.reader_voices_delete_again
import resources.translations.reader_voices_mobile_data_download_now
import resources.translations.reader_voices_mobile_data_message
import resources.translations.reader_voices_mobile_data_message_no_size
import resources.translations.reader_voices_mobile_data_title
import resources.translations.reader_voices_mobile_data_not_now
import resources.translations.reader_voices_delete_message
import resources.translations.reader_voices_delete_message_no_size
import resources.translations.reader_voices_delete_pack
import resources.translations.reader_voices_delete_title
import resources.translations.reader_voices_delete_using
import resources.translations.reader_voices_in_use
import resources.translations.reader_voices_in_use_caption
import resources.translations.reader_voices_language
import resources.translations.reader_voices_natural_book_language
import resources.translations.reader_voices_natural_english_only
import resources.translations.reader_voices_natural_header
import resources.translations.reader_voices_natural_intro
import resources.translations.reader_voices_needs_internet
import resources.translations.reader_voices_offline
import resources.translations.reader_voices_high_quality
import resources.translations.reader_voices_phone_filter_note
import resources.translations.reader_voices_phone_header
import resources.translations.reader_voices_phone_header_web
import resources.translations.reader_voices_region_other
import resources.translations.reader_voices_system_description
import resources.translations.reader_voices_system_description_web
import resources.translations.reader_voices_system_description_ios
import resources.translations.reader_voices_in_use_for_now
import resources.translations.reader_voices_title
import resources.translations.reader_voices_voice_numbered
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ownvoice.OWN_VOICE
import com.retro99.base.ownvoice.OwnVoiceAvailability
import com.retro99.reader.ui.tts.OWN_VOICE_ID
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow

/** A pending request to show the Supertonic terms; [voiceId] is selected once they are accepted. */
import resources.translations.reader_listening_recorded_narration
import resources.translations.reader_listening_built_in_voice
import resources.translations.reader_listening_who_reads
import resources.translations.reader_listening_press_play_for_narration
import resources.translations.reader_listening_narrator
import resources.translations.reader_listening_choose_voice_intro
import resources.translations.reader_listening_narration_included
import resources.translations.reader_listening_natural_voices
import resources.translations.reader_listening_natural_voices_detail
import resources.translations.reader_listening_natural_voices_detail_web
import resources.translations.reader_listening_manage_voices
import resources.translations.reader_listening_manage_voices_detail

private data class TermsRequest(val voiceId: String?)

/**
 * Bottom sheet listing natural voice packs and the phone's own voices. A pack downloads, updates
 * and deletes as one object, so its state lives in the pack card header, never on voice rows.
 */
@Composable
internal fun VoicesSheet(
    voices: List<TtsVoice>,
    selectedVoiceId: String?,
    pendingVoiceId: String?,
    bookLanguage: String?,
    preparingVoicePackage: NeuralVoicePackage?,
    preparationProgress: TtsPreparationProgress?,
    failedVoicePackage: NeuralVoicePackage?,
    packNeededFreeBytes: Long?,
    deletingVoicePackage: NeuralVoicePackage?,
    pendingMobileDataPack: NeuralVoicePackage?,
    onConfirmMobileData: () -> Unit,
    onDeclineMobileData: () -> Unit,
    hasAcceptedSupertonicTerms: Boolean,
    previewingVoiceKey: String?,
    isPreviewPlaying: Boolean,
    isEink: Boolean,
    onVoiceSelected: (String?) -> Unit,
    onDownloadPackage: (NeuralVoicePackage) -> Unit,
    onUpdatePackage: (NeuralVoicePackage) -> Unit,
    onDeletePackage: (NeuralVoicePackage) -> Unit,
    onRetryPackage: (NeuralVoicePackage) -> Unit,
    onCancelPreparation: () -> Unit,
    onAcceptTermsAndDownload: () -> Unit,
    onAcceptTermsAndSelect: (String) -> Unit,
    onPreviewVoice: (String?, String) -> Unit,
    onStopPreview: () -> Unit,
    onClose: () -> Unit,
    /** The speech server was set up, changed or removed: the voice list is read again. */
    onSpeechServerChanged: () -> Unit = {},
    /** Back to Listen inside the same panel, including before playback starts. */
    onBackToReadAloud: (() -> Unit)? = null,
    listeningChooser: Boolean = false,
    recordedNarration: Boolean = false,
    usingRecordedNarration: Boolean = false,
    onSelectRecordedNarration: () -> Unit = {},
) {
    val colors = Ember.colors
    val wideWeb = LocalWebPointerLayout.current
    var showVoiceManagement by remember { mutableStateOf(false) }
    // One scroll state per page (QA-BUG-2750 and the Who reads reset after it): neither page inherits the other's offset.
    val whoReadsListState = rememberLazyListState()
    val voicesListState = rememberLazyListState()
    val choosing = listeningChooser && !showVoiceManagement
    val panelBack = when {
        showVoiceManagement -> { { showVoiceManagement = false } }
        listeningChooser || LocalListenPanel.current || wideWeb -> onBackToReadAloud
        else -> null
    }
    val previewText = stringResource(StringRes.reader_tts_preview_default)
    val systemGroups = remember(voices) { voices.toSystemVoiceGroups() }
    val neuralVoices = remember(voices) { voices.filter { voice -> voice.isNeural } }
    val packs = remember(neuralVoices) {
        // The speech server has no pack card (nothing to download): its own card follows the packs.
        NeuralVoicePackage.entries.filter { pack ->
            pack != NeuralVoicePackage.ENDPOINT && neuralVoices.any { voice -> voice.neuralVoicePackage == pack }
        }
    }
    val languages = remember(voices, bookLanguage) { voices.voiceLanguages(systemGroups, bookLanguage) }
    val phoneLanguage = remember { Locale.current.language }
    val defaultLanguage = remember(languages, bookLanguage, phoneLanguage) {
        defaultVoiceLanguage(
            availableCodes = systemGroups.map { group -> group.languageCode.lowercase() }.toSet(),
            bookLanguage = bookLanguage,
            phoneLanguage = phoneLanguage,
        )
    }
    var languageCode by remember(defaultLanguage) { mutableStateOf(defaultLanguage) }
    var termsRequest by remember { mutableStateOf<TermsRequest?>(null) }
    var packagePendingDeletion by remember { mutableStateOf<NeuralVoicePackage?>(null) }
    var licensePack by remember { mutableStateOf<NeuralVoicePackage?>(null) }
    var showBetterVoices by remember { mutableStateOf(false) }
    var showSpeechServer by remember { mutableStateOf(false) }
    val missingAppleVoice = if (showsAppleVoices) missingAppleVoiceName(selectedVoiceId, voices) else null
    var licenseText by remember { mutableStateOf("") }
    // "Your own voice": null on web and iPhone and while OWN_VOICE is off, so nothing appears there.
    val ownVoice = if (OWN_VOICE) rememberOwnVoiceFeature() else null
    val ownVoiceState by (ownVoice?.state ?: remember { MutableStateFlow(OwnVoiceUiState()) }).collectAsState()
    var ownVoiceLicence by remember { mutableStateOf(false) }
    LaunchedEffect(ownVoice) { ownVoice?.refresh() }
    LaunchedEffect(Unit) {
        licenseText = runCatching { Res.readBytes(SUPERTONIC_LICENSE_RESOURCE).decodeToString() }
            .getOrDefault("")
    }

    fun packState(pack: NeuralVoicePackage): PackUiState = derivePackState(
        voicePackage = pack,
        voices = voices,
        preparingPackage = preparingVoicePackage,
        progress = preparationProgress,
        failedPackage = failedVoicePackage,
        neededFreeBytes = packNeededFreeBytes,
        deletingPackage = deletingVoicePackage,
        hasAcceptedTerms = hasAcceptedSupertonicTerms,
    )

    val languageLabel = languages.firstOrNull { language -> language.code == languageCode }?.label
        ?: voiceLanguageLabel(languageCode, systemLabel = null)
    val noteLanguageCode = bookLanguage?.primaryLanguageCode()?.takeIf { code -> code.isNotBlank() }
        ?: languageCode
    val noteLanguageLabel = languages.firstOrNull { language -> language.code == noteLanguageCode }?.label
        ?: voiceLanguageLabel(noteLanguageCode, systemLabel = null)
    val phoneVoices = systemGroups.firstOrNull { group -> group.languageCode.lowercase() == languageCode }
        ?.voices.orEmpty()
    val regionGroups = remember(phoneVoices) { phoneVoices.toRegionGroups() }
    val selectedVoice = voices.firstOrNull { voice -> voice.id == selectedVoiceId }
    val inUseLabel = when {
        usingRecordedNarration -> stringResource(StringRes.reader_listening_recorded_narration)
        choosing && selectedVoice == null -> stringResource(StringRes.reader_listening_built_in_voice)
        else -> selectedVoice.inUseLabel(voices)
    }

    if (showSpeechServer) {
        SpeechServerSheet(
            onDismiss = { showSpeechServer = false },
            onSaved = onSpeechServerChanged,
            onRemoved = {
                if (selectedVoiceId == com.retro99.reader.ui.tts.ENDPOINT_VOICE_ID) onVoiceSelected(null)
                onSpeechServerChanged()
            },
        )
    }
    if (!showSpeechServer && termsRequest == null) ReaderSheet(docked = false, onDismiss = voicesSheetDismiss(showBetterVoices, { showBetterVoices = false }, panelBack, onClose), footer = null) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (showBetterVoices) {
                BetterVoicesPage(languageLabel, isEink, maxHeight * 0.94f) { showBetterVoices = false }
            } else Column(
                Modifier
                    .fillMaxWidth()
                    // Full height, as the other reader sheets that list things (QA-BUG-2303); in the panel, all of it.
                    .then(if (LocalListenPanel.current) Modifier.fillMaxHeight() else Modifier.height(maxHeight * 0.94f))
                    .navigationBarsPadding(),
            ) {
                if (wideWeb && panelBack != null && !listeningChooser) {
                    // The wide web keeps the old header; the back arrow is the phone panel's (R5 redesigns the wide layout).
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        EmberButton("‹ " + stringResource(StringRes.reader_tts_read_aloud), panelBack, style = EmberButtonStyle.Text)
                        Spacer(Modifier.weight(1f))
                        LocalReaderPanelPin.current?.invoke()
                        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Close, stringResource(StringRes.general_close), tint = colors.ink)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = if (wideWeb) 24.dp else 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!wideWeb || listeningChooser) {
                        IconButton(onClick = panelBack ?: onClose, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(StringRes.general_back), tint = colors.ink)
                        }
                    }
                    Column(Modifier.weight(1f).padding(start = if (wideWeb) 12.dp else 4.dp)) {
                        Text(
                            stringResource(if (choosing) StringRes.reader_listening_who_reads else StringRes.reader_voices_title),
                            modifier = Modifier.semantics { heading() }.listenPanelTitleFocus(),
                            style = Ember.type.screenTitle.copy(fontSize = 26.sp),
                            color = colors.ink,
                        )
                        Text(stringResource(StringRes.reader_voices_in_use, inUseLabel), color = colors.ink2, fontSize = 13.sp)
                    }
                    if (wideWeb && listeningChooser) {
                        LocalReaderPanelPin.current?.invoke()
                        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Close, stringResource(StringRes.general_close), tint = colors.ink)
                        }
                    } else if (!wideWeb) {
                        // One way out, the back arrow (QA-BUG-2303): no X beside it.
                        LocalReaderPanelPin.current?.invoke()
                    }
                }
                // Who reads and the Voices page share this list: the Voices page opens at its top (QA-BUG-2750), Who reads keeps its place on Back.
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).selectableGroup(),
                    state = if (showVoiceManagement) voicesListState else whoReadsListState,
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (choosing) {
                        item(key = "listen-intro") {
                            Text(stringResource(StringRes.reader_listening_choose_voice_intro), color = colors.ink2, fontSize = 14.sp)
                        }
                        if (recordedNarration) {
                            item(key = "recorded-narration") {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    VoicesSectionLabel(stringResource(StringRes.reader_listening_recorded_narration))
                                    Text(stringResource(StringRes.reader_listening_press_play_for_narration), color = colors.ink2, fontSize = 14.sp)
                                    VoiceRow(
                                        title = stringResource(StringRes.reader_listening_narrator),
                                        caption = stringResource(StringRes.reader_listening_narration_included),
                                        selected = usingRecordedNarration,
                                        available = true,
                                        isEink = isEink,
                                        isPreviewing = false,
                                        isPreviewPlaying = false,
                                        onSelect = onSelectRecordedNarration,
                                        onPreview = {},
                                        onStopPreview = onStopPreview,
                                        hasPreview = false,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                    if (missingAppleVoice != null) {
                        item(key = "apple-voice-missing") {
                            AppleVoiceMissingNote(missingAppleVoice, isEink) { showBetterVoices = true }
                        }
                    }
                    if (packs.isNotEmpty() || !choosing) item(key = "natural-header") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            VoicesSectionLabel(stringResource(if (choosing) StringRes.reader_listening_natural_voices else StringRes.reader_voices_natural_header))
                            Text(
                                if (choosing) {
                                    stringResource(if (isWebPlatform()) StringRes.reader_listening_natural_voices_detail_web else StringRes.reader_listening_natural_voices_detail)
                                } else when (naturalVoicesNote(noteLanguageCode)) {
                                    NaturalVoicesNote.Intro -> stringResource(StringRes.reader_voices_natural_intro)
                                    NaturalVoicesNote.BookLanguage ->
                                        stringResource(StringRes.reader_voices_natural_book_language, noteLanguageLabel)
                                    NaturalVoicesNote.SlovenianArtur ->
                                        stringResource(StringRes.reader_voices_natural_artur)
                                    NaturalVoicesNote.EnglishOnly -> stringResource(
                                        StringRes.reader_voices_natural_english_only,
                                        noteLanguageLabel,
                                    )
                                },
                                color = colors.ink2,
                                fontSize = 14.sp,
                            )
                        }
                    }
                    packs.forEach { pack ->
                        item(key = "pack-${pack.name}") {
                            val state = packState(pack)
                            val packVoices = neuralVoices.filter { voice -> voice.neuralVoicePackage == pack }
                            VoicePackCard(
                                voicePackage = pack,
                                voices = packVoices,
                                state = state,
                                hasAcceptedTerms = hasAcceptedSupertonicTerms,
                                selectedVoiceId = selectedVoiceId.takeUnless { choosing && usingRecordedNarration },
                                pendingVoiceId = pendingVoiceId,
                                listeningChooser = choosing,
                                previewingVoiceKey = previewingVoiceKey,
                                isPreviewPlaying = isPreviewPlaying,
                                isEink = isEink,
                                actions = VoicePackActions(
                                    onDownload = { onDownloadPackage(pack) },
                                    onReviewTerms = { termsRequest = TermsRequest(voiceId = null) },
                                    onUpdate = { onUpdatePackage(pack) },
                                    onDelete = { packagePendingDeletion = pack },
                                    onRetry = { onRetryPackage(pack) },
                                    onCancel = onCancelPreparation,
                                    onOpenLicence = { licensePack = pack },
                                ),
                                onVoiceClick = { voice ->
                                    when {
                                        state.areVoicesSelectable -> onVoiceSelected(voice.id)
                                        state is PackUiState.TermsRequired ->
                                            termsRequest = TermsRequest(voiceId = voice.id)
                                        state is PackUiState.NotDownloaded -> onVoiceSelected(voice.id)
                                    }
                                },
                                onPreview = { voice -> onPreviewVoice(voice.id, previewText) },
                                onStopPreview = onStopPreview,
                            )
                        }
                    }
                    if (choosing) {
                        item(key = "built-in-voice") {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                val label = stringResource(StringRes.reader_listening_built_in_voice)
                                val systemSelected = !usingRecordedNarration && selectedVoice?.isNeural != true
                                val previewVoice = selectedVoice?.takeIf { systemSelected }?.id
                                val hint = stringResource(
                                    when {
                                        isWebPlatform() -> StringRes.reader_voices_system_description_web
                                        showsAppleVoices -> StringRes.reader_voices_system_description_ios
                                        else -> StringRes.reader_voices_system_description
                                    },
                                )
                                VoicesSectionLabel(label)
                                VoiceRow(
                                    title = selectedVoice?.takeIf { systemSelected }?.inUseLabel(voices) ?: label,
                                    caption = hint,
                                    selected = systemSelected,
                                    available = true,
                                    isEink = isEink,
                                    isPreviewing = previewingVoiceKey == (previewVoice ?: TTS_SYSTEM_VOICE_KEY),
                                    isPreviewPlaying = isPreviewPlaying,
                                    onSelect = { onVoiceSelected(previewVoice) },
                                    onPreview = { onPreviewVoice(previewVoice, previewText) },
                                    onStopPreview = onStopPreview,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        item(key = "manage-voices") {
                            Column(
                                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                                    .clickable(role = Role.Button) { showVoiceManagement = true }
                                    .padding(12.dp),
                            ) {
                                Text(stringResource(StringRes.reader_listening_manage_voices), color = colors.ink, fontWeight = FontWeight.Bold)
                                Text(stringResource(StringRes.reader_listening_manage_voices_detail), color = colors.ink2, fontSize = 13.sp)
                            }
                        }
                    } else {
                        if (ownVoice != null && ownVoiceState.availability != OwnVoiceAvailability.Hidden) {
                            item(key = "own-voice") {
                                OwnVoiceCard(
                                    feature = ownVoice,
                                    state = ownVoiceState,
                                    bookLanguage = bookLanguage,
                                    selectedVoiceId = selectedVoiceId,
                                    isEink = isEink,
                                    onUseVoice = { onVoiceSelected(OWN_VOICE_ID) },
                                    onVoiceDeleted = { onVoiceSelected(null) },
                                    onOpenLicence = { ownVoiceLicence = true },
                                )
                            }
                        }
                        if (!isWebPlatform()) item(key = "speech-server") {
                            SpeechServerCard(
                                voices = voices,
                                selectedVoiceId = selectedVoiceId,
                                previewingVoiceKey = previewingVoiceKey,
                                isPreviewPlaying = isPreviewPlaying,
                                isEink = isEink,
                                previewText = previewText,
                                onVoiceSelected = onVoiceSelected,
                                onPreviewVoice = onPreviewVoice,
                                onStopPreview = onStopPreview,
                                onChanged = onSpeechServerChanged,
                                onOpenSetup = { showSpeechServer = true },
                            )
                        }
                        item(key = "phone-header") {
                            Row(
                                Modifier.fillMaxWidth().padding(top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                    VoicesSectionLabel(stringResource(if (isWebPlatform()) StringRes.reader_voices_phone_header_web else StringRes.reader_voices_phone_header))
                                    Text(
                                        stringResource(StringRes.reader_voices_phone_filter_note, languageLabel),
                                        color = colors.ink2,
                                        fontSize = 14.sp,
                                    )
                                }
                                LanguageChip(
                                    languages = languages,
                                    selectedCode = languageCode,
                                    isEink = isEink,
                                    onSelect = { code -> languageCode = code },
                                )
                            }
                        }
                        if (showsAppleVoices) {
                            item(key = "better-voices") {
                                BetterVoicesCard(isEink) { showBetterVoices = true }
                            }
                        }
                        item(key = "phone-voices") {
                            PhoneVoicesCard(
                                regionGroups = regionGroups,
                                languageLabel = languageLabel,
                                appleVoiceMissing = missingAppleVoice != null,
                                selectedVoiceId = selectedVoiceId,
                                previewingVoiceKey = previewingVoiceKey,
                                isPreviewPlaying = isPreviewPlaying,
                                isEink = isEink,
                                previewText = previewText,
                                onVoiceSelected = onVoiceSelected,
                                onPreviewVoice = onPreviewVoice,
                                onStopPreview = onStopPreview,
                            )
                        }
                    }
                }
            }
        }
    }

    termsRequest?.let { request ->
        SupertonicTermsSheet(
            sizeMb = neuralVoices
                .firstNotNullOfOrNull { voice ->
                    voice.takeIf { candidate -> candidate.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC }
                        ?.downloadSizeBytes
                }
                ?.toNetworkMegabytes(),
            isEink = isEink,
            onDismiss = { termsRequest = null },
            onViewLicense = { licensePack = NeuralVoicePackage.SUPERTONIC },
            onAccept = {
                termsRequest = null
                val voiceId = request.voiceId
                if (voiceId != null) onAcceptTermsAndSelect(voiceId) else onAcceptTermsAndDownload()
            },
        )
    }

    packagePendingDeletion?.let { pack ->
        val packVoices = neuralVoices.filter { voice -> voice.neuralVoicePackage == pack }
        DeletePackDialog(
            packName = pack.shortName(),
            voiceCount = packVoices.size,
            sizeMb = packVoices.firstNotNullOfOrNull { voice -> voice.downloadSizeBytes }
                ?.toNetworkMegabytes(),
            voiceInUse = selectedVoice?.takeIf { voice -> voice.neuralVoicePackage == pack }?.displayName(),
            onDismiss = { packagePendingDeletion = null },
            onConfirm = {
                packagePendingDeletion = null
                onDeletePackage(pack)
            },
        )
    }

    pendingMobileDataPack?.let { pack ->
        val sizeMb = neuralVoices.firstOrNull { voice -> voice.neuralVoicePackage == pack }
            ?.let { voice -> (if (voice.updateAvailable) voice.updateSizeBytes else null) ?: voice.downloadSizeBytes }
            ?.toNetworkMegabytes()
        EmberDialog(
            onDismissRequest = onDeclineMobileData,
            title = stringResource(StringRes.reader_voices_mobile_data_title),
            actions = listOf(
                EmberDialogAction(
                    label = stringResource(StringRes.reader_voices_mobile_data_download_now),
                    style = EmberDialogActionStyle.Neutral,
                    onClick = onConfirmMobileData,
                ),
                EmberDialogAction(
                    label = stringResource(StringRes.reader_voices_mobile_data_not_now),
                    style = EmberDialogActionStyle.Main,
                    onClick = onDeclineMobileData,
                ),
            ),
            body = buildAnnotatedString {
                append(
                    if (sizeMb != null) {
                        stringResource(StringRes.reader_voices_mobile_data_message, pack.shortName(), sizeMb)
                    } else {
                        stringResource(StringRes.reader_voices_mobile_data_message_no_size, pack.shortName())
                    },
                )
            },
        )
    }

    if (ownVoiceLicence) {
        SupertonicLicenseDialog(
            licenseText = stringResource(StringRes.reader_own_voice_licence_text),
            title = stringResource(StringRes.reader_own_voice_licence_title),
            onDismiss = { ownVoiceLicence = false },
        )
    }

    licensePack?.let { pack ->
        if (pack == NeuralVoicePackage.PIPER_SL_ARTUR) {
            SupertonicLicenseDialog(
                licenseText = stringResource(StringRes.reader_tts_artur_license_text),
                title = stringResource(StringRes.reader_tts_artur_license_title),
                onDismiss = { licensePack = null },
            )
        } else {
            SupertonicLicenseDialog(licenseText = licenseText, onDismiss = { licensePack = null })
        }
    }
}

@Composable
private fun PhoneVoicesCard(
    regionGroups: List<SystemRegionGroup>,
    languageLabel: String,
    appleVoiceMissing: Boolean,
    selectedVoiceId: String?,
    previewingVoiceKey: String?,
    isPreviewPlaying: Boolean,
    isEink: Boolean,
    previewText: String,
    onVoiceSelected: (String?) -> Unit,
    onPreviewVoice: (String?, String) -> Unit,
    onStopPreview: () -> Unit,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(20.dp)
    val otherRegion = stringResource(StringRes.reader_voices_region_other)
    val offline = stringResource(StringRes.reader_voices_offline)
    val needsInternet = stringResource(StringRes.reader_voices_needs_internet)
    val highQuality = stringResource(StringRes.reader_voices_high_quality)
    Column(
        Modifier
            .fillMaxWidth()
            .clipFill(colors.surface, shape)
            .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.ink else colors.line, shape),
    ) {
        GroupHeader(stringResource(StringRes.reader_voices_default_group))
        VoiceRow(
            title = stringResource(StringRes.reader_tts_system_voice),
            caption = when {
                selectedVoiceId == null -> stringResource(StringRes.reader_voices_in_use_caption)
                appleVoiceMissing -> stringResource(StringRes.reader_voices_system_description_ios, languageLabel) +
                    " · " + stringResource(StringRes.reader_voices_in_use_for_now)
                showsAppleVoices -> stringResource(StringRes.reader_voices_system_description_ios, languageLabel)
                else -> stringResource(if (isWebPlatform()) StringRes.reader_voices_system_description_web else StringRes.reader_voices_system_description)
            },
            selected = selectedVoiceId == null || appleVoiceMissing,
            available = true,
            isEink = isEink,
            isPreviewing = previewingVoiceKey == TTS_SYSTEM_VOICE_KEY,
            isPreviewPlaying = isPreviewPlaying,
            onSelect = { onVoiceSelected(null) },
            onPreview = { onPreviewVoice(null, previewText) },
            onStopPreview = onStopPreview,
        )
        regionGroups.forEach { group ->
            Divider(isEink)
            GroupHeader(group.regionLabel.ifBlank { otherRegion })
            (if (showsAppleVoices) group.voices.sortedAppleFirst() else group.voices).forEach { row ->
                val voice = row.voice
                val facts = listOfNotNull(
                    if (voice.requiresNetwork) needsInternet else offline,
                    // On iPhone the quality is the Premium or Enhanced pill instead.
                    highQuality.takeIf { voice.isHighQuality && !showsAppleVoices },
                ).joinToString(" · ")
                val numbered = stringResource(StringRes.reader_voices_voice_numbered, row.number)
                VoiceRow(
                    title = row.title { numbered },
                    caption = facts,
                    selected = voice.id == selectedVoiceId,
                    available = true,
                    isEink = isEink,
                    isPreviewing = previewingVoiceKey == voice.id,
                    isPreviewPlaying = isPreviewPlaying,
                    onSelect = { onVoiceSelected(voice.id) },
                    onPreview = { onPreviewVoice(voice.id, previewText) },
                    onStopPreview = onStopPreview,
                    badge = if (showsAppleVoices) appleQualityBadge(voice.quality, isEink) else null,
                )
            }
        }
    }
}

@Composable
private fun GroupHeader(text: String) {
    Text(
        text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
            .semantics { heading() },
        color = Ember.colors.ink2,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun DeletePackDialog(
    packName: String,
    voiceCount: Int,
    sizeMb: Int?,
    voiceInUse: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val removes = if (sizeMb != null) {
        stringResource(StringRes.reader_voices_delete_message, voiceCount, packName, sizeMb)
    } else {
        stringResource(StringRes.reader_voices_delete_message_no_size, voiceCount, packName)
    }
    val using = voiceInUse?.let { name -> stringResource(StringRes.reader_voices_delete_using, name) }
    val again = stringResource(StringRes.reader_voices_delete_again)
    val boldRemoved = "all $voiceCount $packName voices"
    val keyFact = emberDialogKeyFact()
    val message = buildAnnotatedString {
        appendWithBold(removes, boldRemoved, keyFact)
        if (using != null && voiceInUse != null) {
            append(" ")
            appendWithBold(using, voiceInUse, keyFact)
        }
        append(" ")
        append(again)
    }
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.reader_voices_delete_title, packName),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.general_cancel),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
            EmberDialogAction(
                label = stringResource(StringRes.reader_voices_delete_pack),
                style = EmberDialogActionStyle.Destructive,
                onClick = onConfirm,
            ),
        ),
        body = message,
    )
}

private fun AnnotatedString.Builder.appendWithBold(text: String, bold: String, style: SpanStyle) {
    val start = text.indexOf(bold)
    if (start < 0) {
        append(text)
        return
    }
    append(text.substring(0, start))
    withStyle(style) { append(bold) }
    append(text.substring(start + bold.length))
}

@Composable
internal fun VoicesSectionLabel(text: String) {
    Text(
        text.uppercase(),
        modifier = Modifier.semantics { heading() },
        style = Ember.type.eyebrow,
        color = Ember.colors.accentText,
    )
}

private data class VoiceLanguage(val code: String, val label: String)

@Composable
private fun LanguageChip(
    languages: List<VoiceLanguage>,
    selectedCode: String,
    isEink: Boolean,
    onSelect: (String) -> Unit,
) {
    val colors = Ember.colors
    var expanded by remember { mutableStateOf(false) }
    val label = languages.firstOrNull { language -> language.code == selectedCode }?.label
        ?: selectedCode.uppercase()
    val description = stringResource(StringRes.reader_voices_language)
    Box {
        Row(
            Modifier
                .heightIn(min = 48.dp)
                .clip(CircleShape)
                .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.ink else colors.chipBorder, CircleShape)
                .clickable(role = Role.DropdownList, onClickLabel = description) { expanded = true }
                .padding(start = 16.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = colors.ink)
        }
        EmberDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            languages.forEach { language ->
                DropdownMenuItem(
                    text = { Text(language.label) },
                    onClick = {
                        expanded = false
                        onSelect(language.code)
                    },
                )
            }
        }
    }
}

private fun TtsVoice.languageCode(): String = locale.primaryLanguageCode()

/**
 * Languages the chip offers: those with system voices, plus the book's language so the default
 * is always selectable. Labels come from the device's own voice names where known.
 */
private fun List<TtsVoice>.voiceLanguages(
    systemGroups: List<SystemVoiceGroup>,
    bookLanguage: String?,
): List<VoiceLanguage> {
    val labels = systemGroups.associate { group -> group.languageCode.lowercase() to group.languageLabel }
    val codes = systemGroups.map { group -> group.languageCode.lowercase() } +
        listOfNotNull(bookLanguage?.primaryLanguageCode()?.takeIf { code -> code.isNotBlank() }) +
        ENGLISH_LANGUAGE_CODE
    return codes
        .distinct()
        .map { code ->
            VoiceLanguage(
                code = code,
                label = voiceLanguageLabel(code, labels[code]),
            )
        }
        .sortedBy { language -> language.label }
}

/** What the Voices sheet's scrim, Escape and system Back do: leave the top page, not the panel. */
internal fun voicesSheetDismiss(
    showBetterVoices: Boolean,
    closeBetterVoices: () -> Unit,
    panelBack: (() -> Unit)?,
    onClose: () -> Unit,
): () -> Unit = if (showBetterVoices) closeBetterVoices else panelBack ?: onClose
