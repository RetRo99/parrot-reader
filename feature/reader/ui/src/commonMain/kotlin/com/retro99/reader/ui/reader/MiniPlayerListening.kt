package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.navigationevent.NavigationEventInfo
import com.retro99.base.formatClockTime
import com.retro99.base.formatPlaybackRate
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberDialogFrame
import com.retro99.base.ui.compose.EmberDialogSize
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberSheetTitle
import com.retro99.base.ui.compose.EmberStepper
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.reader.domain.ReaderPlaybackSpeedRepository
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.ui.audiobook.AudiobookPlaybackHost
import com.retro99.reader.ui.playback.ListeningSource
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.playback.NowPlayingProvider
import com.retro99.reader.ui.playback.SleepTimer
import com.retro99.translations.StringRes
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.audiobook_sleep_turn_off
import resources.translations.audiobook_speed_global
import resources.translations.book_detail_audiobook
import resources.translations.error_unknown
import resources.translations.general_back
import resources.translations.general_close
import resources.translations.library_first_open
import resources.translations.listen_line_paused
import resources.translations.listen_line_playing
import resources.translations.mini_player_full_audiobook
import resources.translations.mini_player_listening_ended
import resources.translations.mini_player_pause
import resources.translations.mini_player_play
import resources.translations.mini_player_timer_paused
import resources.translations.reader_audio_sleep_minutes
import resources.translations.reader_audio_sleep_off
import resources.translations.reader_audio_sleep_timer
import resources.translations.reader_audio_speed
import resources.translations.reader_listening_end_of_chapter
import resources.translations.reader_listening_recorded_narration
import resources.translations.reader_overlay_listening
import resources.translations.reader_tts_read_aloud
import resources.translations.sleep_timer_add_minutes
import resources.translations.sleep_timer_custom
import resources.translations.sleep_timer_start

private enum class ListeningPage { Summary, Speed, Timer, CustomTimer }

/** Mounted in the app shell even when closed so accepted setting writes finish after dismissal. */
@Composable
fun MiniPlayerListening(
    opened: NowPlayingInfo?,
    wide: Boolean,
    onClose: () -> Unit,
    onOpenBook: (NowPlayingInfo) -> Unit,
    onSessionChanged: (NowPlayingInfo) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val writes = remember { Mutex() }
    if (opened == null) return

    val playback = koinInject<NowPlayingProvider>()
    val settings = koinInject<ReaderSettingsRepository>()
    val playbackSpeed = koinInject<ReaderPlaybackSpeedRepository>()
    val timer = koinInject<SleepTimer>()
    val audiobooks = koinInject<AudiobookPlaybackHost>()
    val now by playback.nowPlayingInfo.collectAsState()
    val playing by playback.isPlaying.collectAsState()
    val session = opened.listeningSession
    val current = now?.takeIf { it.listeningSession == session }
    val audiobook = if (current?.source == ListeningSource.Audiobook) {
        audiobooks.currentBook?.takeIf { it.serverId == session.serverId }?.let { audiobooks.playerFor(session.bookUuid) }
    } else null
    val ended = now == null || (!playing && audiobook != null &&
        audiobook.currentTrackIndex == audiobook.trackCount - 1 &&
        audiobook.currentTrackDurationMs > 0L && audiobook.currentPositionMs >= audiobook.currentTrackDurationMs)
    val place = remember(session, playing) {
        if (current != null && current.source != ListeningSource.ReadAloud) {
            val position = audiobook?.currentPositionMs ?: playback.positionMs
            val chapter = audiobook?.let { player ->
                player.chapterTimeline?.let { timeline ->
                    timeline.bookTimeMs(player.currentTrackIndex, player.currentPositionMs)
                        ?.let(timeline::indexAt)
                        ?.let { timeline.chapters.getOrNull(it)?.title }
                }
            }
            listOfNotNull(chapter, position?.let(::formatClockTime)).joinToString(" · ").takeIf { it.isNotBlank() }
        } else null
    }
    val readerSettings by remember(settings) { settings.getReaderSettings() }.collectAsState(null)
    val runningTimer by timer.state.collectAsState()
    val chapterTimer by timer.chapterEndSession.collectAsState()
    var speed by remember(session) { mutableStateOf<Float?>(null) }
    var speedError by remember(session) { mutableStateOf(false) }
    var expired by remember(session) { mutableStateOf(false) }

    LaunchedEffect(session, now?.listeningSession) {
        now?.takeIf { it.listeningSession != session }?.let(onSessionChanged)
    }
    LaunchedEffect(session, timer) {
        timer.expiredBook.collect { if (it == session.bookUuid) expired = true }
    }
    val selectedSpeed = speed ?: readerSettings?.let(session.source.speedSetting.read)
    fun whenCurrent(action: () -> Unit) {
        if (playback.nowPlayingInfo.value?.listeningSession == session) action()
    }
    MiniPlayerListeningPanel(
        info = current ?: opened,
        ended = ended,
        place = place,
        playing = playing,
        wide = wide,
        speed = selectedSpeed,
        speedError = speedError,
        remainingMs = runningTimer?.remainingMs,
        chosenMs = runningTimer?.chosenMs,
        chapterEnd = chapterTimer == session,
        canEndAtChapter = playback.supportsChapterSleepTimer(session),
        customMinutes = timer.lastCustomMinutes,
        timerExpired = expired && !playing,
        onClose = onClose,
        onOpenBook = { whenCurrent { onOpenBook(current ?: opened) } },
        onPlayPause = { whenCurrent { expired = false; playback.togglePlayPause() } },
        onSpeed = { value ->
            whenCurrent {
                val previous = selectedSpeed
                speed = value
                speedError = false
                scope.launch {
                    writes.withLock {
                        if (playback.setListeningSpeed(session, value)) {
                            val saved = playbackSpeed.savePlaybackSpeed(session.source.speedSetting, value)
                            if (saved.isErr && speed == value) speedError = true
                        } else if (speed == value) {
                            speed = previous
                            speedError = true
                        }
                    }
                }
            }
        },
        onStartTimer = { minutes -> whenCurrent { expired = false; timer.start(minutes * SleepTimer.MS_PER_MINUTE, session = session) } },
        onCustomTimer = { minutes -> whenCurrent { expired = false; timer.startCustom(minutes, session = session) } },
        onChapterTimer = { whenCurrent { expired = false; timer.startAtChapterEnd(session) } },
        onExtendTimer = { whenCurrent { timer.extend((if (session.source == ListeningSource.Audiobook) 10 else 5) * SleepTimer.MS_PER_MINUTE) } },
        onStopTimer = { whenCurrent { timer.cancel() } },
    )
}

@Composable
internal fun MiniPlayerListeningPanel(
    info: NowPlayingInfo,
    ended: Boolean,
    playing: Boolean,
    wide: Boolean,
    speed: Float?,
    speedError: Boolean,
    remainingMs: Long?,
    chosenMs: Long?,
    chapterEnd: Boolean,
    canEndAtChapter: Boolean,
    customMinutes: Int,
    timerExpired: Boolean,
    onClose: () -> Unit,
    onOpenBook: () -> Unit,
    onPlayPause: () -> Unit,
    onSpeed: (Float) -> Unit,
    onStartTimer: (Int) -> Unit,
    onCustomTimer: (Int) -> Unit,
    onChapterTimer: () -> Unit,
    onExtendTimer: () -> Unit,
    onStopTimer: () -> Unit,
    place: String? = null,
) {
    var page by remember(info.listeningSession) { mutableStateOf(ListeningPage.Summary) }
    var minutes by remember(info.listeningSession, customMinutes) { mutableStateOf(customMinutes.coerceIn(5, 180)) }
    val speedRow = remember { FocusRequester() }
    val timerRow = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    var returnFocus by remember { mutableStateOf<FocusRequester?>(null) }
    val isAudiobook = info.source == ListeningSource.Audiobook
    val displayedPage = if (ended) ListeningPage.Summary else page
    val listeningTitle = stringResource(StringRes.reader_overlay_listening)
    val speedTitle = stringResource(StringRes.reader_audio_speed)
    val timerTitle = stringResource(StringRes.reader_audio_sleep_timer)
    val timerValue = when {
        chapterEnd -> stringResource(StringRes.reader_listening_end_of_chapter)
        remainingMs != null -> formatSleepTimerLabel(remainingMs)
        else -> stringResource(StringRes.reader_audio_sleep_off)
    }
    val speedValue = speed?.let { formatPlaybackRate(it.toDouble()) + "×" }
    val back = {
        when (if (ended) ListeningPage.Summary else page) {
            ListeningPage.Summary -> onClose()
            ListeningPage.Speed -> { returnFocus = speedRow; page = ListeningPage.Summary }
            ListeningPage.Timer -> { returnFocus = timerRow; page = ListeningPage.Summary }
            ListeningPage.CustomTimer -> page = ListeningPage.Timer
        }
    }

    val body: @Composable ColumnScope.() -> Unit = {
        BoxWithConstraints(Modifier.fillMaxWidth().testTag("mini-player-listening-panel")) {
            Column(Modifier.fillMaxWidth().heightIn(max = maxHeight)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (displayedPage != ListeningPage.Summary) {
                        IconButton(onClick = back, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(StringRes.general_back), tint = Ember.colors.ink)
                        }
                    }
                    EmberSheetTitle(
                        when (displayedPage) {
                            ListeningPage.Summary -> listeningTitle
                            ListeningPage.Speed -> speedTitle
                            ListeningPage.Timer -> timerTitle
                            ListeningPage.CustomTimer -> stringResource(StringRes.sleep_timer_custom)
                        },
                        Modifier.weight(1f).padding(start = if (displayedPage == ListeningPage.Summary) 8.dp else 0.dp),
                    )
                    IconButton(onClick = onClose, modifier = Modifier.size(48.dp).focusRequester(first)) {
                        Icon(Icons.Default.Close, stringResource(StringRes.general_close), tint = Ember.colors.ink)
                    }
                }
                LaunchedEffect(displayedPage) {
                    val target = returnFocus ?: first
                    withFrameNanos { }
                    target.requestFocus()
                    returnFocus = null
                }
                Column(
                    Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (displayedPage) {
                        ListeningPage.Summary -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                EmberCover(info.coverUrl, info.bookUuid, null, Modifier.size(44.dp, 64.dp), fallbackLabel = info.bookTitle)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(info.bookTitle, color = Ember.colors.ink, style = Ember.type.label,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val source = stringResource(when (info.source) {
                                        ListeningSource.Audiobook -> StringRes.book_detail_audiobook
                                        ListeningSource.Narration -> StringRes.reader_listening_recorded_narration
                                        ListeningSource.ReadAloud -> StringRes.reader_tts_read_aloud
                                    })
                                    val status = stringResource(
                                        if (ended) StringRes.mini_player_listening_ended
                                        else if (playing) StringRes.listen_line_playing else StringRes.listen_line_paused,
                                    )
                                    Text(source, color = Ember.colors.ink2, style = Ember.type.meta)
                                    Text(status, color = Ember.colors.ink2, style = Ember.type.meta,
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                    if (!ended && place != null) Text(place, color = Ember.colors.ink2, style = Ember.type.meta)
                                }
                                if (!ended) {
                                    IconButton(
                                        onClick = onPlayPause,
                                        modifier = Modifier.size(48.dp).emberFocusRing(CircleShape)
                                            .clipFill(Ember.colors.accent, CircleShape),
                                    ) {
                                        ReadAloudPlayPauseContent(
                                            isOn = playing, isBusy = false,
                                            label = stringResource(if (playing) StringRes.mini_player_pause else StringRes.mini_player_play),
                                            tint = Ember.colors.onAccent, ringSize = 44.dp,
                                        )
                                    }
                                }
                            }
                            if (!ended) {
                                if (timerExpired) Text(
                                    stringResource(StringRes.mini_player_timer_paused),
                                    color = Ember.colors.ink2,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                                Column(Modifier.fillMaxWidth().clipFill(Ember.colors.bg, RoundedCornerShape(20.dp))) {
                                    EmberSettingRow(speedTitle, null, Modifier.focusRequester(speedRow),
                                        icon = Icons.Outlined.Tune, enabled = speed != null, onClick = { page = ListeningPage.Speed },
                                        trailing = { MiniPlayerSettingValue(speedValue.orEmpty()) })
                                    EmberRowDivider()
                                    EmberSettingRow(timerTitle, null, Modifier.focusRequester(timerRow),
                                        icon = Icons.Outlined.Bedtime, onClick = { page = ListeningPage.Timer },
                                        trailing = { MiniPlayerSettingValue(timerValue) })
                                }
                                EmberButton(
                                    stringResource(if (isAudiobook) StringRes.mini_player_full_audiobook else StringRes.library_first_open),
                                    onOpenBook, modifier = Modifier.fillMaxWidth(), style = EmberButtonStyle.Outline,
                                    icon = Icons.Outlined.MenuBook,
                                )
                            }
                        }
                        ListeningPage.Speed -> {
                            if (speedError) Text(stringResource(StringRes.error_unknown), color = Ember.colors.error)
                            if (speed != null && isAudiobook) {
                                Text(stringResource(StringRes.audiobook_speed_global), color = Ember.colors.ink2)
                                EmberStepper(speedTitle, speedValue.orEmpty(), speed > 0.5f, speed < 2f,
                                    onDecrease = { onSpeed((speed - 0.25f).coerceAtLeast(0.5f)) },
                                    onIncrease = { onSpeed((speed + 0.25f).coerceAtMost(2f)) })
                            } else if (speed != null) {
                                EmberCard(contentPadding = 0.dp) {
                                    LISTENING_SPEEDS.forEachIndexed { index, value ->
                                        if (index > 0) EmberRowDivider()
                                        EmberSettingRow(formatPlaybackRate(value.toDouble()) + "×", null,
                                            selected = value == speed, onClick = { onSpeed(value); back() })
                                    }
                                }
                            }
                        }
                        ListeningPage.Timer -> {
                            if (remainingMs != null) {
                                Text(timerValue, color = Ember.colors.ink, style = Ember.type.screenTitle)
                                EmberButton(
                                    stringResource(StringRes.sleep_timer_add_minutes, if (isAudiobook) 10 else 5),
                                    onExtendTimer, style = EmberButtonStyle.Soft, modifier = Modifier.fillMaxWidth(),
                                )
                            } else if (chapterEnd) {
                                Text(timerValue, color = Ember.colors.ink, style = Ember.type.screenTitle)
                            }
                            if (remainingMs != null || chapterEnd) {
                                EmberButton(stringResource(StringRes.audiobook_sleep_turn_off),
                                    { onStopTimer(); back() }, style = EmberButtonStyle.Outline, modifier = Modifier.fillMaxWidth())
                            }
                            EmberCard(contentPadding = 0.dp) {
                                (if (isAudiobook) listOf(15, 30) else listOf(15, 30, 60)).forEachIndexed { index, preset ->
                                    if (index > 0) EmberRowDivider()
                                    EmberSettingRow(stringResource(StringRes.reader_audio_sleep_minutes, preset), null,
                                        selected = chosenMs == preset * SleepTimer.MS_PER_MINUTE,
                                        onClick = { onStartTimer(preset); back() })
                                }
                                if (canEndAtChapter) {
                                    EmberRowDivider()
                                    EmberSettingRow(stringResource(StringRes.reader_listening_end_of_chapter), null,
                                        selected = chapterEnd, onClick = { onChapterTimer(); back() })
                                }
                                EmberRowDivider()
                                EmberSettingRow(stringResource(StringRes.sleep_timer_custom), null,
                                    onClick = { page = ListeningPage.CustomTimer })
                            }
                        }
                        ListeningPage.CustomTimer -> {
                            EmberStepper(timerTitle, stringResource(StringRes.reader_audio_sleep_minutes, minutes), minutes > 5, minutes < 180,
                                onDecrease = { minutes = (minutes - 5).coerceAtLeast(5) },
                                onIncrease = { minutes = (minutes + 5).coerceAtMost(180) })
                            EmberButton(stringResource(StringRes.sleep_timer_start), {
                                onCustomTimer(minutes)
                                returnFocus = timerRow
                                page = ListeningPage.Summary
                            }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
        if (!isWebPlatform() || !wide) {
            NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = back)
        }
    }
    if (isWebPlatform() && wide) {
        NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = back)
    }
    if (wide) {
        EmberDialogFrame(onDismiss = onClose, size = EmberDialogSize.S, showClose = false, alignEnd = true, onBack = back, content = body)
    } else {
        CompositionLocalProvider(LocalWebPointerLayout provides false) {
            EmberBottomSheet(
                onDismiss = onClose,
                dismissInContent = true,
                // On web our handler backs out of a setting before dismissing the sheet.
                dismissOnBackPress = !isWebPlatform(),
                content = body,
            )
        }
    }
}


@Composable
private fun MiniPlayerSettingValue(value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(value, color = Ember.colors.ink2, style = Ember.type.meta)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Ember.colors.ink2)
    }
}
