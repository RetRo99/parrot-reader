package com.retro99.reader.ui.audiobook

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.base.formatClockTime
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberStepper
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.durationText
import com.retro99.reader.ui.reader.SleepFadeOutRow
import com.retro99.reader.ui.reader.formatSleepTimerLabel
import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.translations.StringRes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import resources.translations.audio_skip_silence
import resources.translations.audio_smart_rewind
import resources.translations.audio_volume_boost_db
import resources.translations.audiobook_at_speed
import resources.translations.audiobook_autoplay_blocked
import resources.translations.audiobook_back_to_details
import resources.translations.audiobook_book_percent
import resources.translations.audiobook_book_time_left
import resources.translations.audiobook_chapter_number
import resources.translations.audiobook_chapter_of
import resources.translations.audiobook_chapters_count
import resources.translations.audiobook_close_player
import resources.translations.audiobook_forward_10
import resources.translations.audiobook_next_chapter
import resources.translations.audiobook_next_track
import resources.translations.audiobook_playing
import resources.translations.audiobook_preset_minutes
import resources.translations.audiobook_previous_chapter
import resources.translations.audiobook_previous_track
import resources.translations.audiobook_queue_cleared
import resources.translations.audiobook_queue_next
import resources.translations.audiobook_restart_chapter
import resources.translations.audiobook_restart_track
import resources.translations.audiobook_rewind_10
import resources.translations.audiobook_set_timer
import resources.translations.audiobook_sleep_custom
import resources.translations.audiobook_sleep_ended
import resources.translations.audiobook_sleep_fading
import resources.translations.audiobook_sleep_stops_in
import resources.translations.audiobook_sleep_turn_off
import resources.translations.audiobook_speed_sound
import resources.translations.audiobook_starting
import resources.translations.audiobook_track_number
import resources.translations.audiobook_track_of
import resources.translations.audiobook_tracks_count
import resources.translations.audiobook_try_again
import resources.translations.audiobook_unable_to_play
import resources.translations.listen_line_paused
import resources.translations.listen_line_playing
import resources.translations.mini_player_pause
import resources.translations.mini_player_play
import resources.translations.positions_audio_position
import resources.translations.queue_up_next
import resources.translations.reader_audio_sleep_off
import resources.translations.reader_audio_sleep_timer
import resources.translations.reader_tts_preparing
import resources.translations.settings_audio_progress_bar
import resources.translations.sleep_timer_add_minutes

/** The player's column on wide windows (docs/wide-layout-plan.txt, section 2). */
private val PlayerMaxWidth = 640.dp

/** Under this the column has no room for the cover above the controls: cover beside them instead. */
private val ShortPlayerHeight = 600.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlayerScreen(
    state: AudioPlayerState,
    callbacks: AudioPlayerCallbacks,
    titleFallback: String = "Audio Player",
    onBack: () -> Unit = callbacks.onClose,
) {

    // A flat Ember page: the blurred cover and its tint are gone (QA-BUG-2285 board), so text always sits on the page colour.
    Scaffold(
        containerColor = Ember.colors.bg,
        contentColor = Ember.colors.ink,
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { padding ->
        // The top bar is drawn in the content, first, not as Scaffold's topBar slot: Scaffold composes that slot
        // after the content, so Tab reached the controls before Close (QA-BUG-1066).
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(StringRes.audiobook_close_player),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                ),
            )
            Box(Modifier.weight(1f).fillMaxWidth().padding(padding)) {
                AudioPlayerContent(state.copy(bookTitle = state.bookTitle.ifEmpty { titleFallback }), callbacks)
            }
        }
    }
}

private class QueueFocusReturn(val beforeMutation: List<QueuedAudiobook>?)

@Composable
private fun AudioPlayerContent(
    state: AudioPlayerState,
    callbacks: AudioPlayerCallbacks,
    modifier: Modifier = Modifier,
) {
    var showTrackSheet by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showExtrasSheet by remember { mutableStateOf(false) }

    val chapterFocus = remember { FocusRequester() }
    val placeFocus = remember { FocusRequester() }
    val queueFocus = remember { FocusRequester() }
    val sleepFocus = remember { FocusRequester() }
    val soundFocus = remember { FocusRequester() }
    var returningFocus by remember { mutableStateOf<FocusRequester?>(null) }
    LaunchedEffect(returningFocus) {
        returningFocus?.let {
            withFrameNanos {}
            runCatching { it.requestFocus() }
            returningFocus = null
        }
    }
    val currentQueue by rememberUpdatedState(state.queue)
    var queueFocusReturn by remember { mutableStateOf<QueueFocusReturn?>(null) }
    var announceQueueCleared by remember { mutableStateOf(false) }

    fun closeQueue(waitForChange: Boolean = false) {
        showQueueSheet = false
        queueFocusReturn = QueueFocusReturn(currentQueue.map { it.entry }.takeIf { waitForChange })
    }

    LaunchedEffect(queueFocusReturn) {
        val request = queueFocusReturn ?: return@LaunchedEffect
        request.beforeMutation?.let { before ->
            // The queue observer may deliver the mutation after the sheet is already closed.
            withTimeoutOrNull(500) {
                snapshotFlow { currentQueue.map { it.entry } }.first { it != before }
            }
        }
        withFrameNanos {}
        val empty = currentQueue.isEmpty()
        runCatching { (if (empty) sleepFocus else queueFocus).requestFocus() }
        announceQueueCleared = empty
        queueFocusReturn = null
    }
    val window = LocalWindowInfo.current.containerSize
    val shortWindow = with(LocalDensity.current) { window.height.toDp() < ShortPlayerHeight }
    val isWide = LocalWindowWidthClass.current != WindowWidthClass.Compact
    val status = stringResource(when {
        state.error != null -> StringRes.audiobook_unable_to_play
        state.isLoading || state.isBuffering -> StringRes.audiobook_starting
        state.isPlaying -> StringRes.listen_line_playing
        state.sleepEndAnnouncement -> StringRes.audiobook_sleep_ended
        else -> StringRes.listen_line_paused
    })
    val place = if (state.trackCount > 1 || state.byChapter) chapterLabel(state) else null
    val controls: @Composable (Boolean) -> Unit = { sidePanel ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (place != null) {
                PlayerRow(
                    focus = placeFocus,
                    eyebrowFirst = true,
                    label = state.trackTitles.getOrNull(state.currentTrackIndex).orEmpty()
                        .withoutRepeatedTrackNumber(state.currentTrackIndex + 1),
                    value = place,
                    onClick = { if (sidePanel) runCatching { chapterFocus.requestFocus() } else showTrackSheet = true },
                )
            }
            AudioPlayerSeekBar(state, callbacks)
            Spacer(Modifier.height(8.dp))
            TransportRow(state, callbacks)
            val speed = state.playbackSpeed
            val bookTime = state.bookTimeLeftMs?.let {
                if (Ember.style.isEink && state.isPlaying) (it / 60_000) * 60_000 else it
            }
            val remaining = bookTime?.let {
                stringResource(StringRes.audiobook_book_time_left, durationText(it))
            }
            val summary = listOfNotNull(
                state.bookProgressPercent?.let { stringResource(StringRes.audiobook_book_percent, "$it%") },
                remaining?.let { if (speed == 1f) it else stringResource(StringRes.audiobook_at_speed, it, speedChipLabel(speed)) },
            )
            val announcement = listOfNotNull(status, place).joinToString(" · ")
            Text(
                announcement,
                Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = Color.Transparent,
            )
            val colors = Ember.colors
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = colors.ink, fontWeight = FontWeight.Bold)) { append(status) }
                    if (summary.isNotEmpty()) append(" · " + summary.joinToString(" · "))
                },
                Modifier.padding(top = 12.dp),
                textAlign = TextAlign.Center,
                style = Ember.type.meta,
                color = colors.ink2,
            )
            if (state.error != null) {
                EmberMessageBox(
                    message = state.error,
                    isError = true,
                    modifier = Modifier.padding(top = 12.dp),
                ) {
                    EmberButton(
                        stringResource(if (state.missingFiles) StringRes.audiobook_back_to_details else StringRes.audiobook_try_again),
                        if (state.missingFiles) callbacks.onMissingFiles else callbacks.onRetry,
                        style = EmberButtonStyle.Outline,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            } else if (state.autoplayBlocked) {
                Text(stringResource(StringRes.audiobook_autoplay_blocked), color = Ember.colors.ink2)
            }
            Spacer(Modifier.height(16.dp))
            PlayerRows(
                state = state,
                queueFocus = queueFocus,
                sleepFocus = sleepFocus,
                soundFocus = soundFocus,
                onQueue = {
                    announceQueueCleared = false
                    queueFocusReturn = null
                    showQueueSheet = true
                    callbacks.onQueueNoticeSeen()
                },
                onSleep = { showSleepSheet = true },
                onOptions = { showExtrasSheet = true },
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val short = isWide && shortWindow
        val shortCoverSize = (maxHeight - 112.dp).coerceIn(80.dp, 220.dp)
        val showPanel = maxWidth >= 840.dp && !shortWindow && place != null
        Row(
            Modifier.align(Alignment.TopCenter)
                .widthIn(max = if (short || showPanel) 968.dp else PlayerMaxWidth)
                .fillMaxSize().padding(horizontal = if (showPanel) 20.dp else 24.dp),
            horizontalArrangement = Arrangement.spacedBy(if (showPanel) 40.dp else 24.dp),
        ) {
            if (short) {
                Column(Modifier.weight(0.4f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    PlayerCover(state, shortCoverSize)
                    PlayerTitles(state)
                }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (!short) {
                    PlayerCover(state, 220.dp)
                    PlayerTitles(state)
                }
                controls(showPanel)
            }
            if (showPanel) {
                Column(
                    Modifier.width(360.dp).fillMaxHeight().padding(bottom = 16.dp)
                        .clipFill(Ember.colors.surface, RoundedCornerShape(16.dp)).padding(top = 12.dp),
                ) { TrackList(state, callbacks.onSelectTrack, chapterFocus) }
            }
        }
    }

    Text(
        if (announceQueueCleared) stringResource(StringRes.audiobook_queue_cleared) else "",
        Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = Color.Transparent,
    )

    if (showQueueSheet) {
        UpNextSheet(
            queue = state.queue,
            onMove = callbacks.onQueueMove,
            onRemove = { book ->
                if (currentQueue.singleOrNull()?.entry == book) closeQueue(waitForChange = true)
                callbacks.onQueueRemove(book)
            },
            onClear = {
                closeQueue(waitForChange = currentQueue.isNotEmpty())
                callbacks.onQueueClear()
            },
            onAllowMobileData = callbacks.onQueueAllowMobileData,
            onDismiss = { closeQueue() },
        )
    }

    if (showTrackSheet) {
        TrackListBottomSheet(
            state = state,
            onTrackSelected = { index ->
                callbacks.onSelectTrack(index)
                showTrackSheet = false
                returningFocus = placeFocus
            },
            onDismiss = { showTrackSheet = false; returningFocus = placeFocus },
        )
    }

    if (showSleepSheet) {
        SleepTimerSheet(state, callbacks, onDismiss = { showSleepSheet = false; returningFocus = sleepFocus })
    }

    if (showExtrasSheet) {
        AudioExtrasSheet(state, callbacks, onDismiss = { showExtrasSheet = false; returningFocus = soundFocus })
    }
}

@Composable
private fun PlayerCover(state: AudioPlayerState, coverSize: Dp) {
    // As on the shelf: a book without a cover (or one that fails to load) shows its initials.
    EmberCover(
        data = state.bookCoverUrl,
        cacheKey = state.bookCoverUrl,
        // The title is the text just below; naming the cover too made TalkBack read it twice.
        contentDescription = null,
        fallbackLabel = state.bookTitle,
        modifier = Modifier.size(coverSize),
        elevation = 0.dp,
        shape = RoundedCornerShape(4.dp),
    )
}

@Composable
private fun PlayerTitles(state: AudioPlayerState) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Text(
        text = state.bookTitle,
        style = Ember.type.screenTitle,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
            .focusRequester(focus).focusable().semantics { heading() },
    )
    state.bookAuthor?.let {
        Text(it, style = Ember.type.author, color = Ember.colors.ink2, textAlign = TextAlign.Center)
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun chapterLabel(state: AudioPlayerState) = stringResource(
    if (state.byChapter) StringRes.audiobook_chapter_of else StringRes.audiobook_track_of,
    state.currentTrackIndex + 1, state.trackCount,
)

@Composable
private fun TransportRow(state: AudioPlayerState, callbacks: AudioPlayerCallbacks, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val isEink = Ember.style.isEink
        val playPauseLabel = stringResource(
            when {
                state.isBuffering -> StringRes.reader_tts_preparing
                state.isPlaying -> StringRes.mini_player_pause
                else -> StringRes.mini_player_play
            },
        )
        val restart = state.currentPositionMs > 3_000L
        val enabled = state.error == null && !state.isLoading
        val hasChaptersOrTracks = state.byChapter || state.trackCount > 1
        val atLastTrack = state.currentTrackIndex >= state.trackCount - 1
        if (hasChaptersOrTracks) IconButton(
            onClick = callbacks.onPreviousTrack,
            enabled = enabled && (state.currentTrackIndex > 0 || restart),
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.SkipPrevious,
                contentDescription = stringResource(when {
                    restart && state.byChapter -> StringRes.audiobook_restart_chapter
                    restart -> StringRes.audiobook_restart_track
                    state.byChapter -> StringRes.audiobook_previous_chapter
                    else -> StringRes.audiobook_previous_track
                }),
                modifier = Modifier.size(32.dp),
            )
        }
        IconButton(
            onClick = callbacks.onSkipBackward,
            enabled = enabled,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Replay10,
                contentDescription = stringResource(StringRes.audiobook_rewind_10),
                modifier = Modifier.size(36.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = callbacks.onPlayPause)
                // The name is on the button: the icons swap through AnimatedContent (both are in
                // the tree mid-swap) and the buffering spinner had none.
                .semantics { contentDescription = playPauseLabel },
            contentAlignment = Alignment.Center,
        ) {
            if (state.isBuffering && !isEink) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(32.dp),
                )
            } else {
                AnimatedContent(
                    targetState = when {
                        state.isBuffering -> Icons.Filled.HourglassEmpty
                        state.isPlaying -> Icons.Filled.Pause
                        else -> Icons.Filled.PlayArrow
                    },
                    transitionSpec = {
                        if (isEink) (EnterTransition.None togetherWith ExitTransition.None).using(null)
                        else (scaleIn(initialScale = 0.4f, animationSpec = tween(150)) + fadeIn(tween(150))) togetherWith
                            (scaleOut(targetScale = 0.4f, animationSpec = tween(150)) + fadeOut(tween(150)))
                    },
                    label = "playPauseIcon",
                ) { icon ->
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
        IconButton(
            onClick = callbacks.onSkipForward,
            enabled = enabled,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Forward10,
                contentDescription = stringResource(StringRes.audiobook_forward_10),
                modifier = Modifier.size(36.dp),
            )
        }
        if (hasChaptersOrTracks) IconButton(
            onClick = callbacks.onNextTrack,
            enabled = enabled && !atLastTrack,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.SkipNext,
                contentDescription = stringResource(if (state.byChapter) StringRes.audiobook_next_chapter else StringRes.audiobook_next_track),
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

/** The four labelled rows under the controls: chapters, up next, sleep timer, audio options (QA-BUG-2308 2310). */
@Composable
private fun PlayerRows(
    state: AudioPlayerState,
    queueFocus: FocusRequester,
    sleepFocus: FocusRequester,
    soundFocus: FocusRequester,
    onQueue: () -> Unit,
    onSleep: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val sleepValue = when {
        state.sleepFading -> stringResource(StringRes.audiobook_sleep_fading)
        state.sleepRemainingMs != null -> stringResource(StringRes.audiobook_sleep_stops_in, formatSleepTimerLabel(state.sleepRemainingMs))
        else -> stringResource(StringRes.reader_audio_sleep_off)
    }
    val extras = state.audioExtras
    val enabled = buildList {
        if (state.playbackSpeed != 1f) add(speedChipLabel(state.playbackSpeed))
        if (state.canSkipSilence && extras.skipSilence) add(stringResource(StringRes.audio_skip_silence))
        if (extras.smartRewind) add(stringResource(StringRes.audio_smart_rewind))
        if (state.canBoostVolume && extras.volumeBoostDb != 0) add(stringResource(StringRes.audio_volume_boost_db, extras.volumeBoostDb))
    }
    val optionsValue = if (enabled.isEmpty()) speedChipLabel(state.playbackSpeed) else enabled.joinToString(" · ")
    Column(
        modifier
            .fillMaxWidth()
            .clipFill(colors.surface, RoundedCornerShape(16.dp))
            .border(1.dp, colors.line, RoundedCornerShape(16.dp)),
    ) {
        state.queue.firstOrNull()?.let { next ->
            PlayerRow(
                stringResource(StringRes.queue_up_next),
                stringResource(StringRes.audiobook_queue_next, state.queue.size, next.title),
                onQueue,
                focus = queueFocus,
                icon = Icons.AutoMirrored.Filled.PlaylistPlay,
            )
            HorizontalDivider(color = colors.line)
        }
        PlayerRow(stringResource(StringRes.reader_audio_sleep_timer), sleepValue, onSleep, focus = sleepFocus, icon = Icons.Outlined.Bedtime)
        HorizontalDivider(color = colors.line)
        PlayerRow(stringResource(StringRes.audiobook_speed_sound), optionsValue, onOptions, focus = soundFocus, icon = Icons.Outlined.Tune)
    }
}

@Composable
private fun PlayerRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    focus: FocusRequester,
    icon: ImageVector? = null,
    eyebrowFirst: Boolean = false,
) {
    val colors = Ember.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .focusRequester(focus)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier.padding(end = 12.dp).size(36.dp).clipFill(colors.navActive, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = colors.navActiveContent, modifier = Modifier.size(20.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            val meta = Ember.type.meta
            val title = Ember.type.label.copy(fontWeight = FontWeight.Bold)
            if (eyebrowFirst) {
                Text(value, style = meta, color = colors.ink2)
                if (label.isNotBlank()) Text(label, style = title, color = colors.ink)
            } else {
                Text(label, style = title, color = colors.ink)
                Text(value, style = meta, color = colors.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.ink2,
        )
    }
}

@Composable
internal fun SleepTimerSheet(state: AudioPlayerState, callbacks: AudioPlayerCallbacks, onDismiss: () -> Unit) {
    AudiobookSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            AudiobookSheetHeading(stringResource(StringRes.reader_audio_sleep_timer), Modifier.padding(bottom = 12.dp))
            AudiobookSleepControls(state, callbacks)
            SleepFadeOutRow()
        }
    }
}

internal const val AUDIOBOOK_SLEEP_EXTEND_MINUTES = 10

@Composable
private fun AudiobookSleepControls(state: AudioPlayerState, callbacks: AudioPlayerCallbacks) {
    var custom by remember { mutableStateOf(false) }
    var minutes by remember { mutableStateOf(state.sleepCustomMinutes.coerceIn(5, 180)) }
    val remaining = state.sleepRemainingMs
    if (remaining == null) {
        Text(stringResource(StringRes.reader_audio_sleep_off), color = Ember.colors.ink2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (preset in listOf(15, 30)) {
                EmberButton(
                    stringResource(StringRes.audiobook_preset_minutes, preset),
                    { callbacks.onStartSleepTimer(preset * 60_000L); custom = false },
                    style = EmberButtonStyle.Outline,
                )
            }
            EmberButton(stringResource(StringRes.audiobook_sleep_custom), { custom = !custom }, style = EmberButtonStyle.Outline)
        }
        if (custom) {
            EmberStepper(
                label = null, value = stringResource(StringRes.audiobook_preset_minutes, minutes),
                canDecrease = minutes > 5, canIncrease = minutes < 180,
                onDecrease = { minutes = (minutes - 5).coerceAtLeast(5) },
                onIncrease = { minutes = (minutes + 5).coerceAtMost(180) }, modifier = Modifier.fillMaxWidth(),
            )
            EmberButton(stringResource(StringRes.audiobook_set_timer), { callbacks.onCustomSleepTimer(minutes); custom = false })
        }
    } else {
        Text(stringResource(StringRes.audiobook_sleep_stops_in, formatClockTime(remaining)), style = Ember.type.screenTitle)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EmberButton(
                stringResource(StringRes.sleep_timer_add_minutes, state.sleepExtendMinutes),
                callbacks.onExtendSleepTimer,
                style = EmberButtonStyle.Soft,
            )
            EmberButton(stringResource(StringRes.audiobook_sleep_turn_off), callbacks.onCancelSleepTimer, style = EmberButtonStyle.Outline)
        }
    }
}

private const val SEEK_STEP_MS = 30_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioPlayerSeekBar(
    state: AudioPlayerState,
    callbacks: AudioPlayerCallbacks,
    modifier: Modifier = Modifier,
) {
    val currentPositionMs = if (Ember.style.isEink && state.isPlaying) state.currentPositionMs / 60_000 * 60_000 else state.currentPositionMs
    val totalDurationMs = state.totalDurationMs
    val chapterIndex = state.currentTrackIndex.takeIf { state.byChapter }
    var isDragging by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableStateOf(0L) }
    // What the drag began on: playback may move into the next chapter meanwhile, and the drag must not.
    var dragChapter by remember { mutableStateOf<Int?>(null) }
    var dragTotalMs by remember { mutableStateOf(0L) }

    val displayPosition = if (isDragging) dragPositionMs else currentPositionMs
    val sliderTotalMs = if (isDragging) dragTotalMs else totalDurationMs
    val sliderValue = if (sliderTotalMs > 0) {
        (displayPosition.toFloat() / sliderTotalMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val seekBarDescription = stringResource(StringRes.settings_audio_progress_bar)
    // TalkBack would say only a percentage; the times are what the listener knows.
    val seekBarState = stringResource(
        StringRes.positions_audio_position,
        formatClockTime(displayPosition),
        formatClockTime(totalDurationMs),
    )

    val placeForSemantics = chapterLabel(state)
    val seek: (Long) -> Unit = { offset ->
        val target = offset.coerceIn(0, totalDurationMs.coerceAtLeast(0))
        if (chapterIndex != null) callbacks.onSeekInChapter(chapterIndex, target) else callbacks.onSeek(target)
    }
    val seekSemantics = Modifier.onPreviewKeyEvent {
        if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val delta = when (it.key) {
            Key.DirectionRight, Key.DirectionUp -> SEEK_STEP_MS
            Key.DirectionLeft, Key.DirectionDown -> -SEEK_STEP_MS
            Key.PageUp -> 300_000L
            Key.PageDown -> -300_000L
            else -> return@onPreviewKeyEvent false
        }
        seek(state.currentPositionMs + delta)
        true
    }.semantics {
        contentDescription = seekBarDescription
        stateDescription = listOfNotNull(seekBarState, if (state.trackCount > 1 || state.byChapter) placeForSemantics else null).joinToString(", ")
        progressBarRangeInfo = ProgressBarRangeInfo(sliderValue, 0f..1f, (totalDurationMs / SEEK_STEP_MS).toInt().minus(1).coerceAtLeast(0))
        setProgress { fraction ->
            val requested = (fraction * totalDurationMs).toLong()
            val current = state.currentPositionMs
            seek(if (requested > current) current + SEEK_STEP_MS else if (requested < current) current - SEEK_STEP_MS else current)
            true
        }
    }

    val latestSeek by rememberUpdatedState(seek)
    Column(modifier = modifier.fillMaxWidth()) {
        if (state.error == null && !state.isLoading && totalDurationMs > 0) {
            if (Ember.style.isEink) {
                val colors = Ember.colors
                val shape = RoundedCornerShape(5.dp)
                Box(
                    Modifier.fillMaxWidth().height(48.dp)
                        .then(seekSemantics)
                        .pointerInput(totalDurationMs, chapterIndex) {
                            detectTapGestures { offset -> latestSeek((offset.x / size.width * totalDurationMs).toLong()) }
                        }.focusable(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.fillMaxWidth().height(10.dp).clipFill(colors.surface, shape).border(1.5.dp, colors.line, shape)) {
                        Box(Modifier.fillMaxWidth(sliderValue).fillMaxHeight().background(colors.ink))
                    }
                }
            } else Slider(
                value = sliderValue,
                onValueChange = { newValue ->
                    if (!isDragging) {
                        dragChapter = chapterIndex
                        dragTotalMs = totalDurationMs
                    }
                    isDragging = true
                    dragPositionMs = (newValue * dragTotalMs).toLong()
                },
                onValueChangeFinished = {
                    isDragging = false
                    dragChapter?.let { callbacks.onSeekInChapter(it, dragPositionMs) } ?: callbacks.onSeek(dragPositionMs)
                    dragChapter = null
                },
                modifier = seekSemantics.height(48.dp),
                thumb = { Box(Modifier.size(18.dp).clipFill(Ember.colors.accent, CircleShape)) },
                track = {
                    Box(Modifier.fillMaxWidth().height(4.dp).clipFill(Ember.colors.track, CircleShape)) {
                        Box(Modifier.fillMaxWidth(sliderValue).fillMaxHeight().background(Ember.colors.accent))
                    }
                },
            )
        } else Spacer(Modifier.height(48.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (Ember.style.isEink && state.isPlaying && !isDragging) durationText(displayPosition) else formatClockTime(displayPosition),
                style = MaterialTheme.typography.labelSmall,
                color = Ember.colors.ink2,
            )
            Text(
                text = if (Ember.style.isEink && state.isPlaying && !isDragging) {
                    durationText((totalDurationMs - displayPosition).coerceAtLeast(0))
                } else "−" + formatClockTime((totalDurationMs - displayPosition).coerceAtLeast(0)),
                style = MaterialTheme.typography.labelSmall,
                color = Ember.colors.ink2,
            )
        }

    }
}

@Composable
internal fun TrackListBottomSheet(
    state: AudioPlayerState,
    onTrackSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AudiobookSheet(onDismiss = onDismiss) { TrackList(state, onTrackSelected) }
}

@Composable
private fun TrackList(state: AudioPlayerState, onTrackSelected: (Int) -> Unit, focus: FocusRequester? = null) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.currentTrackIndex, state.trackTitles.size) {
        if (state.currentTrackIndex in state.trackTitles.indices) listState.scrollToItem(state.currentTrackIndex)
    }
        AudiobookSheetHeading(
            requestFocus = focus == null,
            text = stringResource(if (state.byChapter) StringRes.audiobook_chapters_count else StringRes.audiobook_tracks_count, state.trackCount),
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
        )
        LazyColumn(
            state = listState,
            // The highlight sits 12 dp inside the sheet's 24 dp edge; the row's own 12 dp puts the text on it.
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            itemsIndexed(
                items = state.trackTitles,
                key = { index, _ -> index },
            ) { index, title ->
                TrackItemRow(
                    index = index,
                    title = title,
                    lengthMs = state.trackLengthsMs.getOrNull(index),
                    isCurrentTrack = index == state.currentTrackIndex,
                    isPlaying = index == state.currentTrackIndex && state.isPlaying,
                    isBuffering = state.isBuffering,
                    onClick = { onTrackSelected(index) },
                    byChapter = state.byChapter,
                    modifier = if (focus != null && index == state.currentTrackIndex) Modifier.focusRequester(focus) else Modifier,
                )
            }
        }
}

@Composable
private fun TrackItemRow(
    index: Int,
    title: String,
    lengthMs: Long?,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    byChapter: Boolean = false,
) {
    val colors = Ember.colors
    val backgroundColor = if (isCurrentTrack) colors.navActive else Color.Transparent
    val trackStatus = if (isCurrentTrack) stringResource(
        when {
            isBuffering -> StringRes.reader_tts_preparing
            isPlaying -> StringRes.audiobook_playing
            else -> StringRes.listen_line_paused
        },
    ) else null
    val spokenTrackStatus = trackStatus
    val numbered = stringResource(if (byChapter) StringRes.audiobook_chapter_number else StringRes.audiobook_track_number, index + 1)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clipFill(backgroundColor, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            // Give the current button a playback state without the "checked" announcement (QA-BUG-0428).
            .semantics { if (spokenTrackStatus != null) stateDescription = spokenTrackStatus }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${index + 1}",
            style = MaterialTheme.typography.bodyMedium,
            color = if (isCurrentTrack) colors.accentText else colors.ink2,
            modifier = Modifier.width(28.dp),
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title.withoutRepeatedTrackNumber(index + 1).ifBlank { numbered },
                style = MaterialTheme.typography.bodyLarge,
                color = if (isCurrentTrack) colors.navActiveContent else colors.ink,
                fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (trackStatus != null) {
                Text(
                    text = trackStatus,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentText,
                )
            }
        }
        if (lengthMs != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = formatClockTime(lengthMs),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink2,
            )
        }
    }
}
