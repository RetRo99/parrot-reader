package com.retro99.home.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.clipFill
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.audiobook.AudiobookPlaybackHost
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.reader.ListenPlayerRow
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import resources.translations.audiobook_chapter_of
import resources.translations.audiobook_starting
import resources.translations.audiobook_stop_and_hide
import resources.translations.audiobook_track_of
import resources.translations.audiobook_try_again
import resources.translations.audiobook_unable_to_play
import resources.translations.listen_line_paused
import resources.translations.listen_line_playing
import resources.translations.mini_player_pause
import resources.translations.mini_player_play
import resources.translations.mini_player_stop
import resources.translations.mini_player_listening_controls
import resources.translations.reader_tts_preparing

/** The same primary controls as the reader Listen dock, above every tab. */
@Composable
fun MiniPlayer(
    nowPlayingInfo: NowPlayingInfo,
    isPlaying: Boolean,
    onPlayPauseClick: () -> Unit,
    onPlayerClick: () -> Unit,
    onStopClick: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = onPlayerClick,
    audiobookHost: AudiobookPlaybackHost? = null,
    openFocus: FocusRequester? = null,
) {
    // A tonal card, 20 dp from each side and 12 dp above the navigation bar (QA-BUG-2315 board).
    val readerPlayer = nowPlayingInfo.bookType == BookType.EBOOK || nowPlayingInfo.bookType == BookType.READALOUD
    val eink = Ember.style.isEink
    val place = if (readerPlayer) null else rememberAudiobookMiniPlace(audiobookHost, nowPlayingInfo.bookUuid, isPlaying)
    val failed = place?.failed == true
    val loading = place?.loading == true && !failed
    val status = stringResource(when {
        failed -> StringRes.audiobook_unable_to_play
        loading -> StringRes.audiobook_starting
        isPlaying -> StringRes.listen_line_playing
        else -> StringRes.listen_line_paused
    })
    val detail = when {
        failed -> stringResource(StringRes.audiobook_try_again)
        loading -> null
        place?.count != null -> stringResource(if (place.chapters) StringRes.audiobook_chapter_of else StringRes.audiobook_track_of, place.index + 1, place.count)
        else -> place?.percent?.let { "$it%" }
    }
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier
            .then(if (readerPlayer) Modifier else Modifier.fillMaxWidth().wrapContentWidth())
            .padding(start = 20.dp, end = 20.dp, bottom = 12.dp)
            .then(if (readerPlayer) Modifier else Modifier.widthIn(max = 640.dp))
            .fillMaxWidth()
            .then(if (!readerPlayer && !eink) Modifier.shadow(8.dp, shape) else Modifier)
            .clipFill(Ember.colors.surface, shape)
            .border(if (!readerPlayer && eink) 2.dp else 1.dp, Ember.colors.line, shape)
            .testTag("mini-player-card"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ListenPlayerRow(
            kind = nowPlayingInfo.bookType,
            title = nowPlayingInfo.bookTitle,
            state = listOfNotNull(status, detail).joinToString(" · "),
            isPlaying = isPlaying && !failed,
            onPlay = if (failed) onRetry else onPlayPauseClick,
            onOpen = onPlayerClick,
            isLoading = loading,
            failed = failed,
            softTransport = !readerPlayer,
            announceState = !readerPlayer || !isPlaying,
            playLabel = if (failed) stringResource(StringRes.audiobook_try_again)
                else stringResource(when {
                    loading -> StringRes.reader_tts_preparing
                    isPlaying -> StringRes.mini_player_pause
                    else -> StringRes.mini_player_play
                }),
            openLabel = stringResource(StringRes.mini_player_listening_controls, nowPlayingInfo.bookTitle),
            openFocus = openFocus,
            modifier = Modifier.weight(1f),
            cover = {
                // The shelf's own cover: a book without one shows its initials, not a blank (the board's gap).
                EmberCover(
                    data = nowPlayingInfo.coverUrl,
                    cacheKey = nowPlayingInfo.bookUuid,
                    contentDescription = null,
                    fallbackLabel = nowPlayingInfo.bookTitle,
                    modifier = Modifier.padding(end = 8.dp).size(40.dp, 48.dp).testTag("mini-player-cover"),
                    shape = RoundedCornerShape(6.dp),
                )
            },
        )
        if (readerPlayer || ((!isPlaying && !loading) || failed)) IconButton(onClick = onStopClick, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Close, stringResource(if (readerPlayer) StringRes.mini_player_stop else StringRes.audiobook_stop_and_hide), tint = Ember.colors.ink2)
        }
    }
}

/**
 * Animated container for MiniPlayer that slides in/out based on visibility.
 */
@Composable
fun AnimatedMiniPlayer(
    visible: Boolean,
    nowPlayingInfo: NowPlayingInfo?,
    isPlaying: Boolean,
    onPlayPauseClick: () -> Unit,
    onPlayerClick: () -> Unit,
    onStopClick: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = onPlayerClick,
    audiobookHost: AudiobookPlaybackHost? = null,
    openFocus: FocusRequester? = null,
) {
    AnimatedVisibility(
        visible = visible && nowPlayingInfo != null,
        enter = if (Ember.style.isEink) EnterTransition.None else slideInVertically(initialOffsetY = { it }),
        exit = if (Ember.style.isEink) ExitTransition.None else slideOutVertically(targetOffsetY = { it }),
        modifier = modifier,
    ) {
        nowPlayingInfo?.let { info ->
            MiniPlayer(
                nowPlayingInfo = info,
                isPlaying = isPlaying,
                onPlayPauseClick = onPlayPauseClick,
                onPlayerClick = onPlayerClick,
                onStopClick = onStopClick,
                onRetry = onRetry,
                openFocus = openFocus,
                audiobookHost = audiobookHost,
            )
        }
    }
}


private data class AudiobookMiniPlace(
    val loading: Boolean,
    val failed: Boolean,
    val index: Int,
    val count: Int?,
    val chapters: Boolean,
    val percent: Int?,
)

@Composable
private fun rememberAudiobookMiniPlace(host: AudiobookPlaybackHost?, bookUuid: String, isPlaying: Boolean): AudiobookMiniPlace? {
    var place by remember(bookUuid) { mutableStateOf<AudiobookMiniPlace?>(null) }
    LaunchedEffect(host, bookUuid, isPlaying) {
        if (host == null) return@LaunchedEffect
        while (true) {
            place = host.playerFor(bookUuid)?.let { player ->
                val timeline = player.chapterTimeline
                val bookTime = timeline?.bookTimeMs(player.currentTrackIndex, player.currentPositionMs)
                val chapter = if (bookTime == null) null else timeline?.indexAt(bookTime)
                val count = if (chapter == null) player.trackCount.takeIf { it > 1 } else timeline?.chapters?.size
                AudiobookMiniPlace(
                    loading = player.isBuffering,
                    failed = player.hasPlaybackError,
                    index = chapter ?: player.currentTrackIndex,
                    count = count,
                    chapters = chapter != null,
                    percent = if (count == null && !isPlaying && player.currentTrackDurationMs > 0) {
                        (player.currentPositionMs.toDouble() / player.currentTrackDurationMs * 100).toInt().coerceIn(0, 100)
                    } else null,
                )
            }
            delay(500)
        }
    }
    return place
}
