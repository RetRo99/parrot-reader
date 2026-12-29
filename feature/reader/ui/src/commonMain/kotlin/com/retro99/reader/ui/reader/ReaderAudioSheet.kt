package com.retro99.reader.ui.reader

import androidx.compose.ui.semantics.selected
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.base.ui.compose.tipAnchor
import com.retro99.base.ui.compose.literataFamily
import resources.translations.sleep_timer_add_minutes
import resources.translations.sleep_timer_start
import resources.translations.sleep_timer_custom_message
import resources.translations.sleep_timer_custom
import resources.translations.general_cancel
import resources.translations.general_back
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.ui.compose.EmberDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import resources.translations.pronunciation_title
import resources.translations.pronunciation_none
import resources.translations.pronunciation_saved_count
import com.retro99.base.formatPlaybackRate
import com.retro99.reader.ui.playback.SleepTimer
import com.retro99.base.formatClockTime
import resources.translations.saved_listening_bookmark
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardDoubleArrowLeft
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.retro99.base.ui.compose.EmberSwitch
import com.retro99.base.ui.compose.expandedState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberStepper
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.reader.ui.tts.isOwnVoice
import com.retro99.translations.StringRes
import resources.translations.reader_own_voice_title
import resources.translations.langmode_no_book_language
import resources.translations.langmode_target_label
import resources.translations.langmode_row_help
import resources.translations.langmode_bilingual_title
import resources.translations.langmode_bilingual_help
import resources.translations.langmode_bilingual_no_voice
import resources.translations.langmode_bilingual_no_model
import resources.translations.langmode_listen_title
import resources.translations.langmode_download
import resources.translations.langmode_listen_help
import resources.translations.langmode_listen_no_voice
import resources.translations.langmode_listen_no_model
import resources.translations.langmode_same_language
import resources.translations.langmode_row_title
import resources.translations.langmode_lang_en
import resources.translations.langmode_lang_de
import resources.translations.langmode_lang_es
import resources.translations.langmode_lang_fr
import resources.translations.langmode_lang_pt
import resources.translations.langmode_lang_it
import resources.translations.langmode_lang_sl
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_close
import resources.translations.positions_audio_position
import resources.translations.reader_audio_position_in_chapter
import resources.translations.Res
import resources.translations.reader_tts_falling_behind
import resources.translations.reader_tts_prepared_chapter_slow_prepare
import resources.translations.reader_tts_prepared_chapter_failed_title
import resources.translations.reader_tts_prepared_chapter_queue_see
import resources.translations.reader_tts_prepared_chapter_try_again
import resources.translations.reader_tts_stall_offer
import resources.translations.reader_tts_stall_offer_low_storage
import resources.translations.reader_tts_stall_offer_queue_full
import resources.translations.reader_tts_stall_offer_dismiss
import resources.translations.reader_tts_switch_to_supertonic
import resources.translations.reader_tts_switch_to_supertonic_download
import resources.translations.reader_audio_about_left
import resources.translations.reader_audio_back_10
import resources.translations.reader_audio_change
import resources.translations.reader_audio_forward_10
import resources.translations.reader_audio_left_in_chapter
import resources.translations.reader_audio_next_sentence
import resources.translations.endpoint_audio_line
import resources.translations.reader_voices_pack_endpoint
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.reader.ui.navigator.isSpeechServerFailure
import resources.translations.reader_tts_endpoint_key_refused
import resources.translations.reader_tts_endpoint_unreachable
import resources.translations.reader_tts_endpoint_timeout
import resources.translations.reader_tts_endpoint_local_only
import resources.translations.reader_tts_endpoint_failed
import resources.translations.reader_tts_playback_retry
import resources.translations.reader_voices_title
import resources.translations.reader_audio_no_narration
import resources.translations.reader_audio_natural_web
import resources.translations.reader_audio_no_narration_web
import resources.translations.reader_audio_prepared_web
import resources.translations.reader_audio_more_options
import resources.translations.reader_audio_more_options_sub
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.ui.draw.rotate
import resources.translations.reader_audio_only
import resources.translations.reader_audio_only_description
import resources.translations.reader_audio_pitch
import resources.translations.reader_audio_pitch_normal
import resources.translations.reader_audio_pitch_higher
import resources.translations.reader_audio_pitch_lower
import resources.translations.reader_audio_a11y_sleep_off
import resources.translations.reader_audio_a11y_sleep_set
import resources.translations.mini_player_now_playing
import resources.translations.mini_player_paused
import resources.translations.reader_audio_previous_sentence
import resources.translations.reader_audio_sentence
import resources.translations.reader_audio_sentence_of
import resources.translations.reader_audio_sleep_end_of_chapter
import resources.translations.reader_audio_sleep_minutes
import resources.translations.reader_audio_sleep_off
import resources.translations.reader_audio_sleep_timer
import resources.translations.reader_audio_speed
import resources.translations.reader_audio_status_downloaded
import resources.translations.reader_audio_status_downloading
import resources.translations.reader_audio_status_downloading_unknown
import resources.translations.reader_audio_status_failed
import resources.translations.reader_tts_voice_load_failed
import resources.translations.reader_tts_voice_low_memory
import resources.translations.reader_tts_voice_other_in_use
import resources.translations.reader_audio_status_not_downloaded
import resources.translations.reader_audio_status_on_phone
import resources.translations.reader_audio_status_on_phone_web
import resources.translations.reader_audio_status_update
import resources.translations.reader_audio_stop
import resources.translations.reader_overlay_listening
import resources.translations.reader_export_chapter_audio
import kotlin.math.abs
import kotlin.math.roundToInt
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.durationText

import resources.translations.reader_listening_starts_here
import resources.translations.reader_listening_starting
import resources.translations.reader_listening_reading
import resources.translations.reader_listening_paused
import resources.translations.reader_listening_top_of_page
import resources.translations.reader_listening_chapter_start
import resources.translations.reader_listening_start_on_page
import resources.translations.reader_listening_start_at_chapter
import resources.translations.reader_listening_where_you_stopped
import resources.translations.reader_listening_page_you_are_on
import resources.translations.reader_listening_show_on_page
import resources.translations.reader_listening_ten_seconds
import resources.translations.reader_listening_offline_audio
import resources.translations.reader_listening_end_of_chapter
import resources.translations.reader_listening_recorded_narration
import resources.translations.reader_listening_narration_starts_at
import resources.translations.reader_listening_narration_available
import resources.translations.reader_listening_narration_included
import resources.translations.reader_listening_built_in_voice
import resources.translations.reader_listening_natural_voice

internal val LISTENING_SPEEDS = listOf(0.5f, 0.8f, 1f, 1.25f, 1.5f, 2f)
private const val TTS_STEP = 0.1f
private const val MIN_TTS_VALUE = 0.5f
private const val MAX_TTS_VALUE = 2f
private const val LARGE_FONT_SCALE = 1.3f

/** What the audio sheet shows. Narration and device voice each use their own subset. */
internal data class AudioSheetUi(
    val isNarration: Boolean,
    /** The open book's language tag: a Supertonic voice's card names it instead of the voice's "en" tag. */
    val bookLanguage: String? = null,
    val chapterLabel: String,
    /** The page shows somewhere other than the voice's sentence: the header offers "Back to the voice" (RA-49). */
    val isAwayFromVoice: Boolean = false,
    val backToVoiceLabel: String? = null,
    /** False on the last chapter, where "Next chapter" has nowhere to go. */
    val hasNextChapter: Boolean = true,
    /** Reading is on: the button shows Pause ([ReaderViewState.isTransportOn]). */
    val isPlaying: Boolean,
    /** On but nothing audible yet: the button adds a busy ring ([ReaderViewState.isAwaitingAudio]). */
    val isLoading: Boolean,
    val positionMs: Long,
    val totalMs: Long?,
    /** Null while read-aloud has no position to show (TTS-F24). */
    val sentencePosition: TtsSentencePosition?,
    val speed: Float,
    val rate: Float,
    val pitch: Float,
    val voice: TtsVoice?,
    val isVoicePreparing: Boolean,
    val preparationProgress: TtsPreparationProgress?,
    val voiceDownloadFailed: Boolean,
    /** Why the system voice reads instead of the chosen neural one (memory), shown under the play controls while the sheet is open. */
    val voiceNotice: com.retro99.reader.ui.navigator.TtsVoiceFallback? = null,
    /** Why the speech server could not read (key refused, unreachable, too slow, other), shown in place with Retry and a way to another voice. */
    val speechServerFailure: com.retro99.reader.ui.navigator.TtsPlaybackFailureReason? = null,
    val sleepRemainingMs: Long?,
    /** The duration the running timer was started with; null for none or the warning dialog's minutes. */
    val sleepChosenMs: Long? = null,
    /** "End of ch." runs (RA-39). */
    val sleepAtChapterEnd: Boolean = false,
    /** What the custom dialog opens with: the last custom choice. */
    val sleepCustomMinutes: Int = SleepTimer.DEFAULT_CUSTOM_MINUTES,
    val isAudioOnly: Boolean,
    val isEink: Boolean,
    /** Null hides the prepared-chapter row: narration, no read-aloud or no chapter. */
    val preparedChapter: PreparedChapterRowState? = null,
    /** Everything the chapter-audio row knows beyond its own state. */
    val preparedChapterInputs: PreparedChapterRowInputs = PreparedChapterRowInputs(),
    /** What Parrot Cloud adds to that row: one line of status and at most one button. */
    val preparedChapterCloud: PreparedChapterCloudInputs = PreparedChapterCloudInputs(),
    /** Places A and B: the offer to share prepared audio, and the card for audio waiting in Dropbox. */
    val dropboxSheet: DropboxSheetUi = DropboxSheetUi(),
    /** The voice of the prepared audio currently playing, only when it differs from selected. */
    val playingPreparedVoiceLabel: String? = null,
    /** The chosen voice is a downloaded natural one (Kokoro, Supertonic), not the browser's or the phone's. */
    val readingByNaturalVoice: Boolean = false,
    /** RA-15: the chapter's sentences read live because they changed since it was prepared. */
    val preparedReadLive: com.retro99.reader.ui.tts.PreparedReadLive? = null,
    /**
     * Which stretches of the chapter have prepared audio: the lighter fill under the read
     * part of the progress bar (design decision 5). A ready chapter is the whole bar, a
     * partial one or a run from the front is one range from the left edge, and a run
     * started from the middle begins where the reader is — see [preparedRanges].
     */
    val preparedChapterRanges: List<PreparedRange> = emptyList(),
    val showChapterPreparationOffer: Boolean = false,
    val chapterPreparationFeedback: ChapterPreparationFeedback.Reason? = null,
    val canRetryChapterPreparation: Boolean = false,
    /** RA-3 (c): live reading is falling behind right now. */
    val isLiveFallingBehind: Boolean = false,
    /** RA-3: "Switch to Supertonic" under that line, for a Kokoro voice where Supertonic exists. */
    val supertonicSwitch: SupertonicSwitch? = null,
    /** Cast, a voice per character; null hides the row (the web). */
    val cast: CastRowUi? = null,
    /** How many pronunciation fixes reach the book; null hides the row (narration has no synthesized voice to fix). */
    val pronunciationCount: Int? = null,
    /** Language mode rows: shown only where the platform can translate on the device. */
    val languageModeAvailable: Boolean = false,
    val languageModeOn: Boolean = false,
    val languageTarget: String = "en",
    val languageBilingual: Boolean = false,
    val languageListen: Boolean = false,
    /** Read-aloud can speak translations here; false hides the bilingual and Listen translated choices. */
    val readsTranslations: Boolean = true,
    /** Read-aloud can also speak each sentence and its translation (bilingual); false on the web. */
    val readsBilingual: Boolean = true,
    val bilingualHint: com.retro99.reader.ui.tts.BilingualHint? = null,
    val availableVoices: List<TtsVoice> = emptyList(),
    val listeningPreview: ListeningPreview? = null,
    val listeningPlace: String? = null,
    val hasStarted: Boolean = isPlaying || isLoading,
    /** Narration of the Contents chapter's files before and after the one playing ([narrationAround]); 0 for a chapter of one file. */
    val chapterBeforeMs: Long = 0L,
    val chapterAfterMs: Long = 0L,
) {
    /** Estimated time to the end of the chapter; real for narration, sentence-based otherwise. */
    val remainingInChapterMs: Long
        get() = chapterRemainingMs(isNarration, totalMs, positionMs, sentencePosition, rate, voice)
}

/** [AudioSheetUi.remainingInChapterMs], for the web Listen bar too. */
internal fun chapterRemainingMs(
    isNarration: Boolean,
    totalMs: Long?,
    positionMs: Long,
    sentencePosition: TtsSentencePosition?,
    rate: Float,
    voice: TtsVoice?,
): Long = if (isNarration) {
    ((totalMs ?: 0L) - positionMs).coerceAtLeast(0L)
} else {
    // The sentences left at the voice's spoken length, as the chapter-audio row estimates the whole chapter.
    val remainingSentences = sentencePosition?.let { (it.count - it.number).coerceAtLeast(0) } ?: 0
    preparedChapterAudioMs(remainingSentences, null, preparedVoiceKind(voice), null, rate) ?: 0L
}

internal data class AudioSheetActions(
    val onDismiss: () -> Unit,
    val onStop: () -> Unit,
    val onBackToVoice: () -> Unit = {},
    /** Tries the read-aloud start again after a failure of the speech server. */
    val onRetryPlayback: () -> Unit = {},
    /** Puts voice, rate and pitch back to the ones the prepared audio was saved with. */
    val onReadLivePreparedAudio: () -> Unit = {},
    val onUsePreparedAudio: () -> Unit = {},
    val onPrepareRestWithSavedVoice: () -> Unit = {},
    /** RA-35: the row's "Prepare in <voice> instead". */
    val onPrepareInChosenVoice: () -> Unit = {},
    /** Asks for the notification permission through read-aloud's existing flow. */
    val onAllowNotifications: () -> Unit = {},
    val onPlayPause: () -> Unit,
    val onSeek: (Long) -> Unit,
    /** A seek into another file of the Contents chapter, as a time into the chapter's narration; null keeps seeks in the file. */
    val onSeekInChapter: ((Long) -> Unit)? = null,
    val onSkipBack: () -> Unit,
    val onSkipForward: () -> Unit,
    val onPreviousChapter: () -> Unit,
    val onNextChapter: () -> Unit,
    val onSpeed: (Float) -> Unit,
    val onRate: (Float) -> Unit,
    val onPitch: (Float) -> Unit,
    val onChangeVoice: () -> Unit,
    val onStartSleepTimer: (Long) -> Unit,
    val onCancelSleepTimer: () -> Unit,
    val onSleepAtChapterEnd: () -> Unit = {},
    val onCustomSleepTimer: (Int) -> Unit = {},
    val onExtendSleepTimer: () -> Unit = {},
    val onAudioOnly: () -> Unit,
    val onSelectSource: (Boolean) -> Unit,
    /** Bookmarks the sentence being read. */
    val onBookmark: () -> Unit = {},
    val onPrepareChapter: () -> Unit = {},
    val onExportChapterAudio: (() -> Unit)? = null,
    val onContinueChapterPreparation: () -> Unit = onPrepareChapter,
    val onCancelChapterPreparation: () -> Unit = {},
    val onDeletePreparedChapter: () -> Unit = {},
    val onDeletePreparedChapterFromThisPhone: () -> Unit = {},
    val onDownloadPreparedChapter: () -> Unit = {},
    val onManageCloudStorage: () -> Unit = {},
    val onTurnOnDropbox: () -> Unit = {},
    val onDismissDropboxOffer: () -> Unit = {},
    val onDownloadDropboxAudio: () -> Unit = {},
    /** "Turn on" on the backup line: the upload consent. */
    val onTurnOnCloudUploads: () -> Unit = {},
    /** Joins the chapter-audio queue, where the row would once have refused. */
    val onAddChapterToQueue: () -> Unit = {},
    /** Takes the chapter on screen out of the queue. */
    val onRemoveChapterFromQueue: () -> Unit = {},
    /** Opens the "Chapter audio" sheet. */
    val onSeeChapterAudioQueue: () -> Unit = {},
    val onAnswerChapterPreparationOffer: (prepare: Boolean) -> Unit = {},
    val onRetryChapterPreparation: () -> Unit = {},
    /** RA-3: picks the suggested Supertonic voice as the voice picker would (terms already shown). */
    val onSwitchToSupertonic: (SupertonicSwitch) -> Unit = {},
    val onCast: () -> Unit = {},
    val onCastVoices: () -> Unit = {},
    val onRetryCast: () -> Unit = {},
    val onPronunciation: () -> Unit = {},
    val onLanguageMode: (Boolean) -> Unit = {},
    val onLanguageTarget: (String) -> Unit = {},
    val onBilingual: (Boolean) -> Unit = {},
    val onListenTranslated: (Boolean) -> Unit = {},
    val onDownloadTranslation: () -> Unit = {},
    val onPlayFrom: ((ListeningStartPoint) -> Unit)? = null,
    val onPreviewStart: (ListeningStartPoint) -> Unit = {},
)

/** Whether the Listen sheet is the web's side panel. Phones use the modal bottom sheet. */
internal fun listenSheetIsPanel(sheetsArePanels: Boolean, widthClass: WindowWidthClass): Boolean =
    sheetsArePanels && widthClass != WindowWidthClass.Compact

@Composable
internal fun ReaderAudioSheet(
    ui: AudioSheetUi,
    hasNarration: Boolean,
    canSwitchSource: Boolean,
    actions: AudioSheetActions,
    initialMoreOpen: Boolean = false,
) {
    val guide = LocalGuideEvents.current
    PlayerGuideEvents(ui, guide)
    val actions = remember(actions, guide) { actions.tellingTheGuide(guide) }
    val widthClass = LocalWindowWidthClass.current
    val isPanel = listenSheetIsPanel(LocalReaderSheetsArePanels.current, widthClass)
    val canStartOnPage = !ui.isNarration || ui.listeningPreview?.canStartNarrationFromPage == true
    val offersPausedChoice = canStartOnPage && ui.listeningPreview?.hasPausedPlaceAway == true
    var startPoint by remember(ui.hasStarted, ui.isNarration, canStartOnPage, offersPausedChoice) {
        mutableStateOf(
            if (ui.hasStarted || !canStartOnPage) ListeningStartPoint.LAST_LISTENING_PLACE
            else ListeningStartPoint.CURRENT_PAGE,
        )
    }
    LaunchedEffect(ui.isPlaying, ui.isLoading) {
        if (ui.isPlaying || ui.isLoading) startPoint = ListeningStartPoint.LAST_LISTENING_PLACE
    }
    var moreOpen by remember { mutableStateOf(initialMoreOpen) }
    LaunchedEffect(moreOpen) { com.retro99.reader.ui.tts.TtsTrace.log("ui.sheet.more", "open" to moreOpen) }
    val chapter = chapterDisplayTitle(ui.chapterLabel)
    val chapterHeading = remember {
        movableContentOf { title: String, modifier: Modifier ->
            Text(
                title,
                modifier = modifier.semantics { heading() }.listenPanelTitleFocus(),
                color = Ember.colors.ink,
                style = Ember.type.screenTitle.copy(fontSize = 24.sp, lineHeight = 30.sp),
            )
        }
    }
    val colors = Ember.colors
    CompositionLocalProvider(LocalReaderSheetsArePanels provides isPanel) {
        ReaderSheet(
            docked = false,
            onDismiss = { if (moreOpen) moreOpen = false else actions.onDismiss() },
            footer = null,
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val chapterScrolls = maxHeight < 420.dp || LocalDensity.current.fontScale >= 1.5f
                val pinnedTitleHeight = maxHeight * 0.38f
                val fontScale = LocalDensity.current.fontScale
                val inlineTipFits = widthClass == WindowWidthClass.Compact && maxHeight >= 480.dp + 96.dp * (fontScale - 1f).coerceAtLeast(0f)
                val inlineTip = !moreOpen && inlineTipFits && guide.inlinePlayerTipShowing()
                Column(
                    Modifier.fillMaxWidth().heightIn(max = if (isPanel || LocalListenPanel.current) maxHeight else maxHeight * 0.94f)
                        .navigationBarsPadding().padding(horizontal = 24.dp),
                ) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        IconButton(
                            onClick = actions.onDismiss,
                            modifier = Modifier.align(Alignment.TopEnd).offset(x = 12.dp).size(48.dp),
                        ) {
                            Icon(Icons.Default.Close, stringResource(StringRes.general_close), tint = colors.ink)
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(end = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (moreOpen) {
                                IconButton(onClick = { moreOpen = false }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(StringRes.general_back))
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                if (moreOpen) {
                                    Text(
                                        stringResource(StringRes.reader_audio_more_options),
                                        modifier = Modifier.semantics { heading() }.listenPanelTitleFocus(),
                                        color = colors.ink,
                                        style = Ember.type.screenTitle.copy(fontSize = 24.sp, lineHeight = 30.sp),
                                    )
                                } else {
                                    SectionLabel(stringResource(StringRes.reader_overlay_listening))
                                    if (!chapterScrolls) {
                                        // Unusually long metadata must not take the transport's entire viewport.
                                        chapterHeading(
                                            chapter,
                                            Modifier.heightIn(max = pinnedTitleHeight).verticalScroll(rememberScrollState()),
                                        )
                                    }
                                }
                            }
                            LocalReaderPanelPin.current?.invoke()
                        }
                    }
                    val sheetScroll = remember(moreOpen) { ScrollState(0) }
                    val detailsScroll = remember(inlineTip) { ScrollState(0) }
                    Column(
                        Modifier.fillMaxWidth().weight(1f, fill = false)
                            .then(if (inlineTip) Modifier else Modifier.verticalScroll(sheetScroll))
                            .padding(top = 8.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (moreOpen) {
                            MoreListeningOptions(ui, actions)
                        } else {
                            Column(
                                Modifier.fillMaxWidth().then(
                                    if (inlineTip) Modifier.height(128.dp).verticalScroll(rememberScrollState()) else Modifier,
                                ),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (chapterScrolls) chapterHeading(chapter, Modifier)
                                ListeningPlaceCard(ui, startPoint, offersPausedChoice, canStartOnPage && actions.onPlayFrom != null, narrationSeek(ui, actions)) {
                                    startPoint = it
                                    actions.onPreviewStart(it)
                                }
                                if (ui.isAwayFromVoice && ui.isPlaying) {
                                    EmberButton(
                                        ui.backToVoiceLabel ?: stringResource(StringRes.reader_listening_show_on_page),
                                        actions.onBackToVoice,
                                        style = EmberButtonStyle.Text,
                                    )
                                }
                            }
                            if (!ui.isNarration) guide.HintSlot("pl-follow")
                            Box(Modifier.fillMaxWidth()) {
                                if (inlineTipFits) {
                                    Box(Modifier.matchParentSize().tipAnchor("player-inline", fullyVisible = true))
                                }
                                ListeningTransport(ui, actions) {
                                    val playFrom = actions.onPlayFrom
                                    if (playFrom != null && !ui.isPlaying && !ui.isLoading) playFrom(startPoint)
                                    else actions.onPlayPause()
                                }
                            }
                            Column(
                                Modifier.fillMaxWidth().then(
                                    if (inlineTip) Modifier.weight(1f, fill = false).verticalScroll(detailsScroll) else Modifier,
                                ),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (inlineTip) guide.InlinePlayerTip()
                                if (ui.showChapterPreparationOffer || ui.chapterPreparationFeedback != null) {
                                    ChapterPreparationOfferNote(ui, actions)
                                }
                                VoiceNotice(ui.voiceNotice)
                                SpeechServerFailure(ui.speechServerFailure, actions.onRetryPlayback, actions.onChangeVoice)
                                VoiceCard(ui, actions, showSummary = true, canChange = !ui.isNarration || canSwitchSource)
                                if (hasNarration && !ui.isNarration && canSwitchSource) {
                                    Text(stringResource(StringRes.reader_listening_narration_available), color = colors.ink2, fontSize = 13.sp)
                                }
                                ListeningSettingsMenus(ui, actions)
                                MoreListeningRow(open = false) { moreOpen = true }
                                if (ui.hasStarted) {
                                    EmberButton(
                                        stringResource(StringRes.reader_audio_stop),
                                        actions.onStop,
                                        style = EmberButtonStyle.Text,
                                        modifier = Modifier.align(Alignment.CenterHorizontally),
                                    )
                                }
                            }
                        }
                    }
                }
                PlaybackAnnouncements(ui)
            }
        }
    }
}

@Composable
private fun ListeningPlaceCard(
    ui: AudioSheetUi,
    point: ListeningStartPoint,
    offersPausedChoice: Boolean,
    canChoose: Boolean,
    onSeek: (Long) -> Unit,
    onSelect: (ListeningStartPoint) -> Unit,
) {
    val preview = ui.listeningPreview
    val excerpt = when (point) {
        ListeningStartPoint.CURRENT_PAGE -> preview?.pageExcerpt
            .takeIf { !ui.isNarration || preview?.canStartNarrationFromPage == true }
        ListeningStartPoint.CHAPTER_START -> preview?.chapterExcerpt
        ListeningStartPoint.LAST_LISTENING_PLACE -> preview?.voiceExcerpt
    }
    val narrationPosition = if (!ui.isNarration) null else when (point) {
        ListeningStartPoint.CURRENT_PAGE -> preview?.pageNarrationPositionMs
        ListeningStartPoint.CHAPTER_START -> 0L
        ListeningStartPoint.LAST_LISTENING_PLACE -> ui.positionMs
    }
    val narrationWithoutQuote = narrationPosition != null && excerpt == null && !ui.hasStarted
    val title = when {
        ui.isLoading -> stringResource(StringRes.reader_listening_starting)
        ui.isPlaying -> stringResource(StringRes.reader_listening_reading)
        ui.hasStarted -> stringResource(StringRes.reader_listening_paused)
        narrationWithoutQuote -> stringResource(
            StringRes.reader_listening_narration_starts_at,
            formatClockTime(narrationPosition ?: 0L),
            chapterDisplayTitle(ui.chapterLabel),
        )
        else -> stringResource(StringRes.reader_listening_starts_here)
    }
    val place = if (ui.isNarration) null else when (point) {
        ListeningStartPoint.CURRENT_PAGE -> ui.listeningPlace ?: stringResource(StringRes.reader_listening_top_of_page)
        ListeningStartPoint.CHAPTER_START -> stringResource(StringRes.reader_listening_chapter_start)
        ListeningStartPoint.LAST_LISTENING_PLACE -> ui.sentencePosition?.let {
            stringResource(StringRes.reader_audio_sentence_of, it.number, it.count)
        }
    }
    val colors = Ember.colors
    Column(
        Modifier.fillMaxWidth().clipFill(colors.bg, RoundedCornerShape(16.dp))
            .then(if (ui.isEink) Modifier.border(2.dp, colors.line, RoundedCornerShape(16.dp)) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(title, color = colors.ink, fontWeight = FontWeight.Bold)
        excerpt?.let {
            Text(it, modifier = Modifier.noSessionReplay(), color = colors.ink, fontFamily = literataFamily(), fontSize = 16.sp, lineHeight = 23.sp)
        }
        val remaining = ui.remainingInChapterMs.takeIf { !ui.isNarration && it > 0L }?.let {
            stringResource(StringRes.reader_audio_about_left, durationText(it))
        }
        val positionLine = listOfNotNull(place, remaining).joinToString(" · ")
        if (positionLine.isNotBlank()) {
            Text(positionLine, color = colors.ink2, fontSize = 13.sp)
        } else if (!ui.isNarration && ui.hasStarted) {
            Text("\u00A0", modifier = Modifier.semantics { invisibleToUser() }, fontSize = 13.sp)
        }
        if (ui.isNarration) {
            if (ui.totalMs != null && ui.totalMs > 0L) NarrationProgress(ui, onSeek)
        } else {
            val position = ui.sentencePosition
            val progress = position?.let { it.number.toFloat() / it.count } ?: 0f
            val progressName = stringResource(StringRes.reader_audio_position_in_chapter)
            val positionState = position?.let { stringResource(StringRes.reader_audio_sentence_of, it.number, it.count) }
            ReadOnlyProgress(
                progress = progress,
                preparedRanges = ui.preparedChapterRanges,
                isEink = ui.isEink,
                modifier = Modifier.semantics {
                    contentDescription = progressName
                    progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
                    positionState?.let { stateDescription = it }
                },
            )
        }
        if (canChoose && !ui.isPlaying && !ui.isLoading) {
            if (offersPausedChoice) {
                Column(Modifier.selectableGroup()) {
                    listOf(
                        ListeningStartPoint.LAST_LISTENING_PLACE to stringResource(StringRes.reader_listening_where_you_stopped),
                        ListeningStartPoint.CURRENT_PAGE to stringResource(StringRes.reader_listening_page_you_are_on),
                    ).forEach { (value, label) ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = point == value,
                                role = Role.RadioButton,
                                onClick = { onSelect(value) },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = point == value, onClick = null)
                            Text(label, color = colors.ink, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            } else if (!ui.hasStarted) {
                val fromChapter = point == ListeningStartPoint.CHAPTER_START
                EmberButton(
                    stringResource(if (fromChapter) StringRes.reader_listening_start_on_page else StringRes.reader_listening_start_at_chapter),
                    { onSelect(if (fromChapter) ListeningStartPoint.CURRENT_PAGE else ListeningStartPoint.CHAPTER_START) },
                    style = EmberButtonStyle.Text,
                )
            }
        }
    }
}

private data class ListeningMenuOption(val label: String, val selected: Boolean = false, val choose: () -> Unit)

@Composable
private fun ListeningSettingsMenus(ui: AudioSheetUi, actions: AudioSheetActions) {
    var askingMinutes by remember { mutableStateOf(false) }
    val speed = if (ui.isNarration) ui.speed else ui.rate
    val speedTitle = stringResource(StringRes.reader_audio_speed)
    val speedValue = "${formatPlaybackRate(speed.toDouble())}×"
    val minuteMs = SleepTimer.MS_PER_MINUTE
    val sleepOn = ui.sleepAtChapterEnd || ui.sleepRemainingMs != null
    val sleepTitle = stringResource(StringRes.reader_audio_sleep_timer)
    val sleepOff = stringResource(StringRes.reader_audio_sleep_off)
    val sleepEnd = stringResource(StringRes.reader_listening_end_of_chapter)
    val sleepValue = when {
        ui.sleepAtChapterEnd -> sleepEnd
        ui.sleepRemainingMs != null -> formatSleepTimerLabel(ui.sleepRemainingMs)
        else -> sleepOff
    }
    val sleepOptions = buildList {
        add(ListeningMenuOption(sleepOff, !sleepOn, actions.onCancelSleepTimer))
        listOf(SLEEP_SHORT_MINUTES, SLEEP_LONG_MINUTES, 60).forEach { minutes ->
            add(
                ListeningMenuOption(
                    stringResource(StringRes.reader_audio_sleep_minutes, minutes),
                    !ui.sleepAtChapterEnd && ui.sleepRemainingMs != null && ui.sleepChosenMs == minutes * minuteMs,
                ) { actions.onStartSleepTimer(minutes * minuteMs) },
            )
        }
        add(ListeningMenuOption(sleepEnd, ui.sleepAtChapterEnd, actions.onSleepAtChapterEnd))
        add(ListeningMenuOption(stringResource(StringRes.sleep_timer_custom)) { askingMinutes = true })
        if (ui.sleepRemainingMs != null && !ui.sleepAtChapterEnd) {
            add(ListeningMenuOption(stringResource(StringRes.sleep_timer_add_minutes, SLEEP_EXTEND_MINUTES), choose = actions.onExtendSleepTimer))
        }
    }
    val speedOptions = LISTENING_SPEEDS.map { value ->
        ListeningMenuOption("${formatPlaybackRate(value.toDouble())}×", abs(speed - value) < 0.01f) {
            if (ui.isNarration) actions.onSpeed(value) else actions.onRate(value)
        }
    }
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ListeningMenu("$speedTitle $speedValue", speedOptions, Modifier.weight(1f).tipAnchor("speed", fullyVisible = compact))
        ListeningMenu("$sleepTitle · $sleepValue", sleepOptions, Modifier.weight(1f).tipAnchor("sleep", fullyVisible = compact))
    }
    if (askingMinutes) {
        SleepTimerDurationDialog(
            title = sleepTitle,
            message = stringResource(StringRes.sleep_timer_custom_message),
            confirmLabel = stringResource(StringRes.sleep_timer_start),
            dismissLabel = stringResource(StringRes.general_cancel),
            initialMinutes = ui.sleepCustomMinutes,
            onConfirm = { minutes -> askingMinutes = false; actions.onCustomSleepTimer(minutes) },
            onDismiss = { askingMinutes = false },
        )
    }
}

@Composable
private fun ListeningMenu(label: String, options: List<ListeningMenuOption>, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        EmberButton(
            text = label,
            onClick = { expanded = true },
            style = EmberButtonStyle.Outline,
            compact = true,
            modifier = Modifier.fillMaxWidth().expandedState(expanded),
        )
        EmberDropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label, color = Ember.colors.ink) },
                    onClick = { expanded = false; option.choose() },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = option.selected }
                        .then(if (option.selected) Modifier.background(Ember.colors.navActive) else Modifier),
                )
            }
        }
    }
}

@Composable
private fun MoreListeningOptions(ui: AudioSheetUi, actions: AudioSheetActions) {
    BookmarkSentenceRow(ui.isEink, actions.onBookmark)
    if (!ui.isNarration) {
        PitchControl(ui, actions)
        ui.cast?.let { cast -> CastRow(cast, CastRowActions(actions.onCast, actions.onCastVoices, actions.onRetryCast)) }
        ui.pronunciationCount?.let { count -> PronunciationRow(count, ui.isEink, actions.onPronunciation) }
        if (ui.languageModeAvailable) {
            LanguageModeRows(ui.languageModeOn, ui.languageTarget, ui.languageBilingual, ui.bilingualHint, actions.onLanguageMode, actions.onLanguageTarget, actions.onBilingual, ui.languageListen, actions.onListenTranslated, ui.readsTranslations, actions.onDownloadTranslation, ui.readsBilingual)
        }
        if (ui.preparedChapter != null || ui.isLiveFallingBehind ||
            actions.onExportChapterAudio != null || ui.playingPreparedVoiceLabel != null || ui.preparedReadLive != null
        ) {
            SectionLabel(stringResource(StringRes.reader_listening_offline_audio))
            VoiceCard(ui, actions, showSummary = false)
        }
        DropboxSheetBlocks(ui.dropboxSheet, ui.isEink, actions)
    }
    SleepFadeOutRow()
    if (ui.isNarration) AudioOnlyRow(ui.isAudioOnly, ui.isEink, actions.onAudioOnly)
}

/** Speaks [text] through the web's screen-reader regions; elsewhere the live regions do it. */
internal expect fun announceOnWeb(text: String)

/**
 * What a screen reader hears when playback or the sleep timer changes (report P1 #5): empty boxes
 * that carry only a description, as PreparedChapterRow's progress does; the words are on screen.
 */
@Composable
private fun PlaybackAnnouncements(ui: AudioSheetUi) {
    val playState = stringResource(if (ui.isPlaying) StringRes.mini_player_now_playing else StringRes.mini_player_paused)
    val chip = sleepChipFor(ui.sleepRemainingMs, ui.sleepChosenMs, ui.sleepAtChapterEnd)
    // Keyed on the choice, so the countdown ticking does not speak again.
    val chosen = remember(chip) { ui.sleepRemainingMs }
    // Every text is looked up on each pass: on the web a string first asked for in a new branch
    // reads blank until it loads, and the change to it would then go unsaid.
    val texts = mapOf(
        SleepChip.OFF to stringResource(StringRes.reader_audio_a11y_sleep_off),
        SleepChip.SHORT to stringResource(StringRes.reader_audio_a11y_sleep_set, stringResource(StringRes.reader_audio_sleep_minutes, SLEEP_SHORT_MINUTES)),
        SleepChip.LONG to stringResource(StringRes.reader_audio_a11y_sleep_set, stringResource(StringRes.reader_audio_sleep_minutes, SLEEP_LONG_MINUTES)),
        SleepChip.END_OF_CHAPTER to stringResource(StringRes.reader_audio_a11y_sleep_set, stringResource(StringRes.reader_audio_sleep_end_of_chapter)),
        SleepChip.CUSTOM to stringResource(StringRes.reader_audio_a11y_sleep_set, formatSleepTimerLabel(chosen ?: 0L)),
    )
    val timer = texts.getValue(chip)
    // The web says play and pause itself; the timer it is told here, on a change only. The web
    // loads strings late, so the first non-blank text is where it starts, not a change.
    var saidTimer by remember { mutableStateOf("") }
    LaunchedEffect(timer) {
        if (saidTimer.isNotBlank() && timer.isNotBlank()) announceOnWeb(timer)
        saidTimer = timer
    }
    // On the web the boxes would only be stray "Paused" text in the page (report P1 #5).
    if (isWebPlatform()) return
    // Side by side: Android leaves out a node that another one covers exactly.
    Row {
        StatusAnnouncement(playState)
        StatusAnnouncement(timer)
    }
}

/**
 * A live region that says [text] once it changes after the sheet opened, never on opening. 1 dp,
 * because Android leaves a box with no size out of what TalkBack is told.
 */
@Composable
private fun StatusAnnouncement(text: String) {
    // Not state: read and set while composing, the first non-blank text being the one the sheet opened with.
    val seen = remember { object { var opening = ""; var changed = false } }
    if (seen.opening.isBlank()) seen.opening = text
    if (text.isNotBlank() && text != seen.opening) seen.changed = true
    val spoken = text.takeIf { seen.changed }
    Box(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            spoken?.let { contentDescription = it }
        },
    )
}

/** A seek on the chapter bar, [chapterMs] into the Contents chapter's narration: in the file playing, else into another file. */
private fun narrationSeek(ui: AudioSheetUi, actions: AudioSheetActions): (Long) -> Unit = { chapterMs ->
    val fileMs = ui.totalMs ?: 0L
    val inFile = fileSeekMs(chapterMs, ui.chapterBeforeMs, fileMs)
    val other = actions.onSeekInChapter
    when {
        inFile != null -> actions.onSeek(inFile)
        other != null -> other(chapterMs)
        else -> actions.onSeek((chapterMs - ui.chapterBeforeMs).coerceIn(0L, (fileMs - 1L).coerceAtLeast(0L)))
    }
}

/** The file time for [chapterMs] when it falls in the file playing, which starts [beforeMs] into the chapter and lasts [fileMs]. */
internal fun fileSeekMs(chapterMs: Long, beforeMs: Long, fileMs: Long): Long? = (chapterMs - beforeMs).takeIf { it in 0L until fileMs }

@Composable
private fun NarrationProgress(ui: AudioSheetUi, onSeek: (Long) -> Unit) {
    val colors = Ember.colors
    // The whole Contents chapter, its other files included (QA-BUG-NEW-user-email-4); [onSeek] takes a time into it.
    val total = ui.chapterBeforeMs + (ui.totalMs ?: 0L) + ui.chapterAfterMs
    val position = ui.chapterBeforeMs + ui.positionMs
    // While dragging the thumb follows the finger and the seek happens once, on release.
    var dragged by remember { mutableStateOf<Float?>(null) }
    val progress = dragged ?: if (total > 0L) (position.toFloat() / total).coerceIn(0f, 1f) else 0f
    val seekName = stringResource(StringRes.reader_audio_position_in_chapter)
    // TalkBack would say only a percentage; the times are what the listener knows (RA-13).
    val seekState = stringResource(
        StringRes.positions_audio_position,
        formatClockTime((progress * total).toLong()),
        formatClockTime(total),
    )
    EinkAwareSlider(
        value = progress,
        onValueChange = { value -> dragged = value },
        onValueChangeFinished = {
            dragged?.let { value -> if (total > 0L) onSeek((value * total).toLong()) }
            dragged = null
        },
        modifier = Modifier.fillMaxWidth().height(32.dp).semantics {
            contentDescription = seekName
            stateDescription = seekState
        },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatClockTime(position), color = colors.ink2, fontSize = 13.sp)
        Text(
            stringResource(
                StringRes.reader_audio_left_in_chapter,
                formatClockTime(ui.remainingInChapterMs + ui.chapterAfterMs),
            ),
            color = colors.ink2,
            fontSize = 13.sp,
        )
    }
}

/** The line under the voice card: whose voice reads. A downloaded natural voice is not "your browser's voice". */
internal fun deviceVoiceLine(isWeb: Boolean, playingPrepared: Boolean, naturalVoice: Boolean, speechServer: Boolean = false) = when {
    // The text of the book goes to the reader's own server: never "a voice on this phone".
    speechServer && !isWeb -> StringRes.endpoint_audio_line
    !isWeb -> StringRes.reader_audio_no_narration
    // A chapter a phone prepared plays from that audio, not the browser's voice.
    playingPrepared -> StringRes.reader_audio_prepared_web
    naturalVoice -> StringRes.reader_audio_natural_web
    else -> StringRes.reader_audio_no_narration_web
}

@Composable
private fun PitchControl(ui: AudioSheetUi, actions: AudioSheetActions) {
    EmberStepper(
        label = stringResource(StringRes.reader_audio_pitch),
        value = if (abs(ui.pitch - 1f) < 0.01f) {
            stringResource(StringRes.reader_audio_pitch_normal)
        } else {
            "${formatPlaybackRate(ui.pitch.toDouble())}×"
        },
        canDecrease = ui.pitch > MIN_TTS_VALUE + 0.001f,
        canIncrease = ui.pitch < MAX_TTS_VALUE - 0.001f,
        onDecrease = { actions.onPitch(stepped(ui.pitch, -TTS_STEP)) },
        onIncrease = { actions.onPitch(stepped(ui.pitch, TTS_STEP)) },
        decreaseLabel = stringResource(StringRes.reader_audio_pitch_lower),
        increaseLabel = stringResource(StringRes.reader_audio_pitch_higher),
    )
}

/**
 * Why the system voice reads instead of the chosen neural one (memory), right under the play controls. A snackbar is hidden
 * under this sheet, so the open sheet says it itself; it announces itself to a screen reader.
 */
@Composable
private fun VoiceNotice(notice: com.retro99.reader.ui.navigator.TtsVoiceFallback?) {
    val message = when (notice) {
        com.retro99.reader.ui.navigator.TtsVoiceFallback.LOW_MEMORY -> stringResource(StringRes.reader_tts_voice_low_memory)
        com.retro99.reader.ui.navigator.TtsVoiceFallback.LOAD_FAILED -> stringResource(StringRes.reader_tts_voice_load_failed)
        com.retro99.reader.ui.navigator.TtsVoiceFallback.OTHER_VOICE_IN_USE -> stringResource(StringRes.reader_tts_voice_other_in_use)
        else -> return
    }
    Spacer(Modifier.height(12.dp))
    Text(
        message,
        color = Ember.colors.ink,
        fontSize = 14.sp,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun SpeechServerFailure(reason: com.retro99.reader.ui.navigator.TtsPlaybackFailureReason?, onRetry: () -> Unit, onChangeVoice: () -> Unit) {
    if (!reason.isSpeechServerFailure) return
    Spacer(Modifier.height(12.dp))
    EmberMessageBox(
        message = stringResource(
            when (reason) {
                com.retro99.reader.ui.navigator.TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED -> StringRes.reader_tts_endpoint_key_refused
                com.retro99.reader.ui.navigator.TtsPlaybackFailureReason.ENDPOINT_UNREACHABLE -> StringRes.reader_tts_endpoint_unreachable
                com.retro99.reader.ui.navigator.TtsPlaybackFailureReason.ENDPOINT_TIMEOUT -> StringRes.reader_tts_endpoint_timeout
                com.retro99.reader.ui.navigator.TtsPlaybackFailureReason.ENDPOINT_LOCAL_ONLY -> StringRes.reader_tts_endpoint_local_only
                else -> StringRes.reader_tts_endpoint_failed
            },
        ),
        isError = true,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EmberButton(stringResource(StringRes.reader_tts_playback_retry), onRetry, compact = true)
            EmberButton(stringResource(StringRes.reader_voices_title), onChangeVoice, style = EmberButtonStyle.Outline, compact = true)
        }
    }
}

private fun stepped(value: Float, delta: Float): Float =
    ((value + delta) * 10f).roundToInt().div(10f).coerceIn(MIN_TTS_VALUE, MAX_TTS_VALUE)

@Composable
private fun ListeningTransport(ui: AudioSheetUi, actions: AudioSheetActions, onPlayPause: () -> Unit) {
    val colors = Ember.colors
    val label = readAloudPlayPauseLabel(ui.isPlaying, ui.isLoading)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LabelledSkip(
            icon = {
                Icon(
                    if (ui.isNarration) Icons.Default.Replay10 else Icons.Default.KeyboardDoubleArrowLeft,
                    null, tint = colors.ink, modifier = Modifier.size(28.dp),
                )
            },
            label = stringResource(if (ui.isNarration) StringRes.reader_listening_ten_seconds else StringRes.reader_audio_sentence),
            description = stringResource(if (ui.isNarration) StringRes.reader_audio_back_10 else StringRes.reader_audio_previous_sentence),
            onClick = actions.onSkipBack,
            enabled = ui.hasStarted,
            modifier = if (ui.isNarration) Modifier else Modifier.tipAnchor("back"),
        )
        IconButton(
            onClick = onPlayPause,
            modifier = Modifier.size(72.dp)
                .tipAnchor("play", fullyVisible = LocalWindowWidthClass.current == WindowWidthClass.Compact)
                .clipFill(if (ui.isEink) colors.ink else colors.accent, CircleShape),
        ) {
            ReadAloudPlayPauseContent(
                isOn = ui.isPlaying,
                isBusy = ui.isLoading,
                label = label,
                tint = if (ui.isEink) colors.surface else colors.onAccent,
                ringSize = 58.dp,
                iconModifier = Modifier.size(34.dp),
            )
        }
        LabelledSkip(
            icon = {
                Icon(
                    if (ui.isNarration) Icons.Default.Forward10 else Icons.Default.KeyboardDoubleArrowRight,
                    null, tint = colors.ink, modifier = Modifier.size(28.dp),
                )
            },
            label = stringResource(if (ui.isNarration) StringRes.reader_listening_ten_seconds else StringRes.reader_audio_sentence),
            description = stringResource(if (ui.isNarration) StringRes.reader_audio_forward_10 else StringRes.reader_audio_next_sentence),
            onClick = actions.onSkipForward,
            enabled = ui.hasStarted,
        )
    }
}

private const val DISABLED_ALPHA = 0.38f

@Composable
private fun LabelledSkip(
    icon: @Composable () -> Unit,
    label: String,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    Column(
        modifier
            .heightIn(min = 56.dp)
            .widthIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            // The name is "Previous sentence" / "Next sentence", not the shared visible "Sentence" (RA-14).
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        // At 320 dp the skip gets about 54 dp: shrink to fit rather than cut (report P1 #4). No
        // ellipsis: on the web it stops autoSize from shrinking.
        Text(
            label,
            color = if (enabled) colors.ink else colors.ink.copy(alpha = DISABLED_ALPHA),
            fontSize = 13.sp,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 13.sp),
        )
    }
}

/**
 * The voice card, which since the prepare redesign also holds the chapter-audio row under
 * a divider (design decision 1): preparing belongs to the voice, because the audio is made
 * with that voice, rate and pitch.
 */
@Composable
private fun VoiceCard(ui: AudioSheetUi, actions: AudioSheetActions, showSummary: Boolean, canChange: Boolean = true) {
    val colors = Ember.colors
    val onChange = actions.onChangeVoice
    val shape = RoundedCornerShape(20.dp)
    val row = ui.preparedChapter?.let { state -> preparedChapterRowUi(state, ui.preparedChapterInputs) }
    val voice = ui.voice
    val status = when {
        ui.voiceDownloadFailed -> stringResource(StringRes.reader_audio_status_failed)
        ui.isVoicePreparing -> {
            val percent = (ui.preparationProgress as? TtsPreparationProgress.Downloading)?.percentage
            if (percent != null) {
                stringResource(StringRes.reader_audio_status_downloading, percent)
            } else {
                stringResource(StringRes.reader_audio_status_downloading_unknown)
            }
        }
        voice?.neuralVoicePackage == NeuralVoicePackage.ENDPOINT -> stringResource(StringRes.reader_voices_pack_endpoint)
        voice == null || !voice.isNeural -> stringResource(if (isWebPlatform()) StringRes.reader_audio_status_on_phone_web else StringRes.reader_audio_status_on_phone)
        voice.updateAvailable -> stringResource(StringRes.reader_audio_status_update)
        voice.isDownloaded -> stringResource(StringRes.reader_audio_status_downloaded)
        else -> stringResource(StringRes.reader_audio_status_not_downloaded)
    }
    val isOwnVoice = voice?.id.isOwnVoice()
    val chosenSystemVoice = voice?.takeIf { selected ->
        !selected.isNeural && ui.availableVoices.any { it.id == selected.id }
    }
    val name = when {
        ui.isNarration -> stringResource(StringRes.reader_listening_recorded_narration)
        isOwnVoice -> stringResource(StringRes.reader_own_voice_title)
        chosenSystemVoice != null -> chosenSystemVoice.inUseLabel(ui.availableVoices)
        else -> voice?.name?.substringBefore('(')?.trim() ?: stringResource(StringRes.reader_listening_built_in_voice)
    }
    val title = if (!ui.isNarration && voice?.isNeural == true && !isOwnVoice && voice.neuralVoicePackage != NeuralVoicePackage.ENDPOINT) {
        "$name · ${stringResource(StringRes.reader_listening_natural_voice)}"
    } else {
        name
    }
    val language = chosenSystemVoice?.let { selected ->
        selected.regionLabel.ifBlank { selected.name.substringBefore('(').trim() }
    } ?: voiceCardLanguage(voice, ui.bookLanguage)
    val detail = if (ui.isNarration) stringResource(StringRes.reader_listening_narration_included)
    else listOfNotNull(language, status).joinToString(" · ")
    // Design decision 3: the slow variant outlines the whole card in the accent, 3 dp on
    // e-ink where there is no colour to carry the emphasis.
    val isSlow = row?.isSlow == true
    val borderWidth = when {
        ui.isEink && isSlow -> 3.dp
        ui.isEink -> 2.dp
        else -> 1.dp
    }
    val borderColor = when {
        ui.isEink -> colors.ink
        isSlow -> colors.accent
        else -> colors.chipBorder
    }
    val fill = if (ui.isEink) colors.surface else colors.bg
    // The clickable summary can disappear under the pointer when it opens Who reads. Draw its
    // rounded fill without a web hit-test clip so Skia never tests a disposed clip (QA-BUG-0751).
    val cardBackground = if (showSummary && isWebPlatform()) Modifier.background(fill, shape) else Modifier.clipFill(fill, shape)
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    Column(
        Modifier
            .fillMaxWidth()
            .then(cardBackground)
            .border(borderWidth, borderColor, shape),
    ) {
        if (showSummary) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(if (canChange) Modifier.tipAnchor("voice", fullyVisible = compact).clickable(role = Role.Button, onClick = onChange) else Modifier)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .background(if (ui.isEink) colors.ink else colors.navActive, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = if (ui.isEink) colors.surface else colors.accentText,
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        title,
                        color = colors.ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        detail,
                        color = colors.ink2,
                        fontSize = 14.sp,
                    )
                }
                if (canChange) Text(
                    stringResource(StringRes.reader_audio_change),
                    color = colors.accentText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            return@Column
        }
        listOfNotNull(
            preparedVoiceCardLine(ui.playingPreparedVoiceLabel),
            preparedReadLiveCardLine(ui.preparedReadLive),
        ).forEach { line ->
            Text(stringResource(line.text, *line.args.toTypedArray()), modifier = Modifier.padding(12.dp), color = colors.ink2)
        }
        val fallingBehindLine = fallingBehindLineShows(ui.isLiveFallingBehind, ui.preparedChapter)
        if (fallingBehindLine) {
            // Right above the row, whose Prepare chapter (or Continue) is the way out.
            Divider(ui.isEink)
            Text(
                stringResource(StringRes.reader_tts_falling_behind),
                color = colors.ink,
                fontSize = 15.sp,
                // RA-3 review: TalkBack says it once when it appears.
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        // RA-3: with the line, or under a slow voice's "You may hear pauses" that stands in for it; never alone.
        ui.supertonicSwitch?.takeIf { supertonicSwitchShows(ui.isLiveFallingBehind, ui.preparedChapter) }?.let { switch ->
            if (!fallingBehindLine) Divider(ui.isEink)
            SwitchToSupertonic(switch, ui.isEink, actions.onSwitchToSupertonic, actions.onChangeVoice)
        }
        ui.preparedChapter?.let { state ->
            Divider(ui.isEink)
            PreparedChapterRow(
                state = state,
                inputs = ui.preparedChapterInputs,
                isEink = ui.isEink,
                actions = PreparedChapterActions(
                    onPrepare = actions.onPrepareChapter,
                    onContinue = actions.onContinueChapterPreparation,
                    onCancel = actions.onCancelChapterPreparation,
                    onDelete = actions.onDeletePreparedChapter,
                    onDeleteFromThisPhone = actions.onDeletePreparedChapterFromThisPhone,
                    onOpenVoices = actions.onChangeVoice,
                    onReadLive = actions.onReadLivePreparedAudio,
                    onUsePrepared = actions.onUsePreparedAudio,
                    onPrepareRest = actions.onPrepareRestWithSavedVoice,
                    onPrepareInChosenVoice = actions.onPrepareInChosenVoice,
                    onAllowNotifications = actions.onAllowNotifications,
                    onDownload = actions.onDownloadPreparedChapter,
                    onManageStorage = actions.onManageCloudStorage,
                    onTurnOnUploads = actions.onTurnOnCloudUploads,
                    // "Add new books automatically" is on the same Parrot Cloud screen.
                    onOpenCloudSettings = actions.onManageCloudStorage,
                    onAddChapterToQueue = actions.onAddChapterToQueue,
                    onRemoveChapterFromQueue = actions.onRemoveChapterFromQueue,
                    onSeeChapterAudioQueue = actions.onSeeChapterAudioQueue,
                ),
                cloud = ui.preparedChapterCloud,
            )
        }
        actions.onExportChapterAudio?.let { export ->
            Divider(ui.isEink)
            EmberButton(
                stringResource(StringRes.reader_export_chapter_audio),
                export,
                modifier = Modifier.fillMaxWidth(),
                style = EmberButtonStyle.Text,
            )
        }
    }
}

@Composable
private fun SwitchToSupertonic(switch: SupertonicSwitch, isEink: Boolean, onSwitch: (SupertonicSwitch) -> Unit, onReviewTerms: () -> Unit) {
    val inPanel = LocalListenPanel.current
    var showTerms by remember { mutableStateOf(false) }
    var showLicense by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = Alignment.CenterEnd) {
        EmberButton(
            switch.downloadMb?.let { mb -> stringResource(StringRes.reader_tts_switch_to_supertonic_download, mb) }
                ?: stringResource(StringRes.reader_tts_switch_to_supertonic),
            {
                if (!switch.needsTerms) onSwitch(switch)
                else if (inPanel) onReviewTerms()
                else showTerms = true
            },
            style = EmberButtonStyle.Text,
        )
    }
    // The voice picker's own terms sheet and licence, then its accept-and-select intent.
    if (showTerms) {
        SupertonicTermsSheet(
            sizeMb = switch.downloadMb,
            isEink = isEink,
            onDismiss = { showTerms = false },
            onViewLicense = { showLicense = true },
            onAccept = {
                showTerms = false
                onSwitch(switch)
            },
        )
    }
    if (showLicense) {
        var licenseText by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            licenseText = runCatching { Res.readBytes(SUPERTONIC_LICENSE_RESOURCE).decodeToString() }.getOrDefault("")
        }
        SupertonicLicenseDialog(licenseText = licenseText, onDismiss = { showLicense = false })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChapterPreparationOfferNote(ui: AudioSheetUi, actions: AudioSheetActions) {
    val feedback = ui.chapterPreparationFeedback
    val needsQueue = feedback == ChapterPreparationFeedback.Reason.QUEUE_FULL && !ui.canRetryChapterPreparation
    val message = when {
        feedback == null -> StringRes.reader_tts_stall_offer
        needsQueue -> StringRes.reader_tts_stall_offer_queue_full
        feedback == ChapterPreparationFeedback.Reason.LOW_STORAGE -> StringRes.reader_tts_stall_offer_low_storage
        else -> StringRes.reader_tts_prepared_chapter_failed_title
    }
    val colors = Ember.colors
    Column(
        Modifier.fillMaxWidth().clipFill(colors.bg, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(message),
            color = colors.ink,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (feedback == null) {
                EmberButton(
                    stringResource(StringRes.reader_tts_prepared_chapter_slow_prepare),
                    { actions.onAnswerChapterPreparationOffer(true) },
                    style = EmberButtonStyle.Outline,
                )
                EmberButton(
                    stringResource(StringRes.reader_tts_stall_offer_dismiss),
                    { actions.onAnswerChapterPreparationOffer(false) },
                    style = EmberButtonStyle.Text,
                )
            } else {
                EmberButton(
                    stringResource(if (needsQueue) StringRes.reader_tts_prepared_chapter_queue_see else StringRes.reader_tts_prepared_chapter_try_again),
                    if (needsQueue) actions.onSeeChapterAudioQueue else actions.onRetryChapterPreparation,
                    style = EmberButtonStyle.Outline,
                )
            }
        }
    }
}

/** What "Pauses in" shows: a timed timer's time left, or for "End of ch." the time left in the chapter. */
internal fun sleepPausesInMs(sleepRemainingMs: Long?, atChapterEnd: Boolean, remainingInChapterMs: Long): Long? =
    if (atChapterEnd) remainingInChapterMs else sleepRemainingMs

@Composable
private fun AudioOnlyRow(checked: Boolean, isEink: Boolean, onToggle: () -> Unit) {
    val colors = Ember.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(StringRes.reader_audio_only),
                color = colors.ink,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(StringRes.reader_audio_only_description),
                color = colors.ink2,
                fontSize = 14.sp,
            )
        }
        EmberSwitch(checked = checked)
    }
}

/** One row, in the other rows' look, that opens the rare listening options in place. */
@Composable
private fun MoreListeningRow(open: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).expandedState(open).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(StringRes.reader_audio_more_options), color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(StringRes.reader_audio_more_options_sub), color = colors.ink2, fontSize = 14.sp)
        }
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.ink2,
            modifier = Modifier.rotate(if (open) 90f else 0f),
        )
    }
}

@Composable
private fun BookmarkSentenceRow(isEink: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
            androidx.compose.material.icons.Icons.Outlined.BookmarkAdd,
            contentDescription = null,
            tint = if (isEink) colors.ink else colors.accentText,
        )
        Spacer(Modifier.width(14.dp))
        Text(
            stringResource(StringRes.saved_listening_bookmark),
            color = colors.ink,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun PronunciationRow(count: Int, isEink: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
            androidx.compose.material.icons.Icons.Outlined.RecordVoiceOver,
            contentDescription = null,
            tint = if (isEink) colors.ink else colors.accentText,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(StringRes.pronunciation_title),
                color = colors.ink,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                if (count == 0) stringResource(StringRes.pronunciation_none) else stringResource(StringRes.pronunciation_saved_count, count),
                color = colors.ink2,
                fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        color = Ember.colors.ink2,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.6.sp,
    )
}

/**
 * The chapter's progress, with the prepared range under the read part like a video
 * buffer (design decision 5). It is the redesign's main passive cue: nothing has to be
 * opened to see that a chapter will play without pauses.
 *
 * [preparedRanges] are drawn first and so only show where they reach past the read part,
 * which is why the preparing and partly-prepared boards show bare track: there, the
 * prepared count sits behind the listener. A chapter prepared from the sentence being read
 * is the case this is a list for: its fill starts at that sentence, not at the left edge.
 */
@Composable
private fun ReadOnlyProgress(
    progress: Float,
    preparedRanges: List<PreparedRange>,
    isEink: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(3.dp)
    val height = if (isEink) 8.dp else 4.dp
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clipFill(colors.track, shape)
            .then(if (isEink) Modifier.border(2.dp, colors.line, shape) else Modifier),
    ) {
        preparedRanges.forEach { range ->
            val start = range.start.coerceIn(0f, 1f)
            val end = range.end.coerceIn(start, 1f)
            if (end <= start) return@forEach
            Row(Modifier.fillMaxWidth().height(height)) {
                if (start > 0f) Spacer(Modifier.weight(start))
                Box(Modifier.weight(end - start).height(height)) {
                    if (isEink) {
                        // No second colour on e-ink, so the range is a dotted fill: 2 dp of
                        // ink every 5 dp, measured off prep-ready-eink.
                        DottedPreparedFill(height)
                    } else {
                        Box(Modifier.fillMaxWidth().height(height).background(colors.preparedRange))
                    }
                }
                if (end < 1f) Spacer(Modifier.weight(1f - end))
            }
        }
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(height)
                .background(if (isEink) colors.ink else colors.accent),
        )
    }
}

/** The e-ink prepared range: a run of 2 dp dashes 3 dp apart, and no animation. */
@Composable
private fun DottedPreparedFill(height: Dp) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(height)) {
        val dashes = (maxWidth / PREPARED_DASH_PERIOD).toInt().coerceAtLeast(1)
        Row(Modifier.fillMaxWidth().height(height)) {
            repeat(dashes) {
                Box(Modifier.width(PREPARED_DASH).height(height).background(Ember.colors.preparedRange))
                Spacer(Modifier.width(PREPARED_DASH_PERIOD - PREPARED_DASH))
            }
        }
    }
}

private val PREPARED_DASH = 2.dp
private val PREPARED_DASH_PERIOD = 5.dp

@Composable
private fun selectedFill(isEink: Boolean): Color = if (isEink) Ember.colors.ink else Ember.colors.accent

@Composable
private fun selectedContent(isEink: Boolean): Color = if (isEink) Ember.colors.surface else Ember.colors.onAccent

/** Language mode for this book: a switch, and the language the translation goes into. */
@Composable
internal fun LanguageModeRows(
    on: Boolean,
    target: String,
    bilingual: Boolean,
    hint: com.retro99.reader.ui.tts.BilingualHint?,
    onToggle: (Boolean) -> Unit,
    onTarget: (String) -> Unit,
    onBilingual: (Boolean) -> Unit,
    listen: Boolean = false,
    onListen: (Boolean) -> Unit = {},
    readsTranslations: Boolean = true,
    onDownloadModels: () -> Unit = {},
    readsBilingual: Boolean = true,
) {
    val colors = Ember.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = on, role = Role.Switch, onValueChange = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(StringRes.langmode_row_title), color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(StringRes.langmode_row_help), color = colors.ink2, fontSize = 14.sp)
        }
        EmberSwitch(checked = on)
    }
    if (on) {
        Text(stringResource(StringRes.langmode_target_label), color = colors.ink2, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.retro99.base.ui.translate.LanguageModeTargets.forEach { (tag, name) ->
                com.retro99.saved.ui.dictionary.DictionaryPill(name, { onTarget(tag) }, tinted = tag == target, selected = tag == target)
            }
        }
        if (readsBilingual && readsTranslations) Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = bilingual, role = Role.Switch, onValueChange = onBilingual),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(StringRes.langmode_bilingual_title), color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(StringRes.langmode_bilingual_help), color = colors.ink2, fontSize = 14.sp)
            }
            EmberSwitch(checked = bilingual)
        }
        if (readsTranslations) Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = listen, role = Role.Switch, onValueChange = onListen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(StringRes.langmode_listen_title), color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(StringRes.langmode_listen_help), color = colors.ink2, fontSize = 14.sp)
            }
            EmberSwitch(checked = listen)
        }
        if ((bilingual || listen) && hint != null) {
            // Named in the app's language ("German" in an English app), so a screen reader says it right.
            val language = languageNameInUi(target)
            Text(
                when (hint) {
                    com.retro99.reader.ui.tts.BilingualHint.NoVoice ->
                        if (listen) stringResource(StringRes.langmode_listen_no_voice, language) else stringResource(StringRes.langmode_bilingual_no_voice, language)
                    com.retro99.reader.ui.tts.BilingualHint.NoModel ->
                        if (listen) stringResource(StringRes.langmode_listen_no_model) else stringResource(StringRes.langmode_bilingual_no_model)
                    com.retro99.reader.ui.tts.BilingualHint.SameLanguage -> stringResource(StringRes.langmode_same_language, language)
                    com.retro99.reader.ui.tts.BilingualHint.NoLanguage -> stringResource(StringRes.langmode_no_book_language)
                },
                color = colors.ink2, fontSize = 14.sp, modifier = Modifier.padding(bottom = 4.dp),
            )
            // The existing download (size, mobile data question, progress) opens from here, not only from a selected word.
            if (hint == com.retro99.reader.ui.tts.BilingualHint.NoModel) {
                com.retro99.saved.ui.dictionary.DictionaryPill(stringResource(StringRes.langmode_download), onDownloadModels, tinted = true)
            }
        }
    }
}

/** The language's name in the app's language ("German" in an English app); the picker keeps each in itself. */
@Composable
internal fun languageNameInUi(tag: String): String = when (tag) {
    "en" -> stringResource(StringRes.langmode_lang_en)
    "de" -> stringResource(StringRes.langmode_lang_de)
    "es" -> stringResource(StringRes.langmode_lang_es)
    "fr" -> stringResource(StringRes.langmode_lang_fr)
    "pt" -> stringResource(StringRes.langmode_lang_pt)
    "it" -> stringResource(StringRes.langmode_lang_it)
    "sl" -> stringResource(StringRes.langmode_lang_sl)
    else -> com.retro99.base.ui.translate.languageDisplayName(tag)
}

/** The Listening panel is the player: tell the guide when it opens and what the person does in it. */
@Composable
private fun PlayerGuideEvents(ui: AudioSheetUi, guide: com.retro99.base.ui.compose.GuideEvents) {
    var wasPlaying by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(ui.isPlaying) {
        guide.playing(ui.isPlaying)
        when (wasPlaying) {
            null -> guide.event("enter:player")
            false -> if (ui.isPlaying) guide.event("play")
            true -> if (!ui.isPlaying) guide.event("pause")
        }
        wasPlaying = ui.isPlaying
    }
    var lastSentence by remember { mutableStateOf(ui.sentencePosition?.number) }
    LaunchedEffect(ui.sentencePosition?.number) {
        val n = ui.sentencePosition?.number
        if (ui.isPlaying && n != null && n != lastSentence) guide.event("sentence")
        lastSentence = n
    }
}

private fun AudioSheetActions.tellingTheGuide(guide: com.retro99.base.ui.compose.GuideEvents) = copy(
    onSkipBack = { guide.event("back"); onSkipBack() },
    onSpeed = { guide.event("speed"); onSpeed(it) },
    onRate = { guide.event("speed"); onRate(it) },
    onChangeVoice = { guide.event("voice"); onChangeVoice() },
    onStartSleepTimer = { guide.event("sleep"); onStartSleepTimer(it) },
    onCancelSleepTimer = { guide.event("sleep"); onCancelSleepTimer() },
    onSleepAtChapterEnd = { guide.event("sleep"); onSleepAtChapterEnd() },
    onCustomSleepTimer = { guide.event("sleep"); onCustomSleepTimer(it) },
)
