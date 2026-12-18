package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_overlay_pause
import resources.translations.reader_overlay_play
import resources.translations.reader_tts_continues_shortly

/** Well inside the 300 ms bar: 250 ms measured 330-350 ms to the first frame on the Fold 3. */
private const val BUSY_SIGN_DELAY_MS = 150L

/** How long a wait lasts before the ring shows; a screenshot of the wait sets it to 0. */
internal val LocalBusySignDelayMs = androidx.compose.runtime.compositionLocalOf { BUSY_SIGN_DELAY_MS }

/** What the play/pause button says: Pause while reading is on, and in a wait that it goes on shortly. */
@Composable
internal fun readAloudPlayPauseLabel(isOn: Boolean, isBusy: Boolean): String = stringResource(
    when {
        isOn && isBusy -> StringRes.reader_tts_continues_shortly
        isOn -> StringRes.reader_overlay_pause
        else -> StringRes.reader_overlay_play
    },
)

/**
 * The inside of every read-aloud play/pause button (D1): Pause while reading is on, Play
 * otherwise, and in a wait for audio a thin ring of the existing loading look around it.
 */
@Composable
internal fun ReadAloudPlayPauseContent(
    isOn: Boolean,
    isBusy: Boolean,
    label: String,
    tint: Color,
    ringSize: Dp,
    iconModifier: Modifier = Modifier,
) {
    val busy = isOn && isBusy
    val ringDelay = LocalBusySignDelayMs.current
    var showRing by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        showRing = false
        if (busy) {
            delay(ringDelay)
            showRing = true
        }
    }
    Box(contentAlignment = Alignment.Center) {
        Icon(
            if (isOn) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = label,
            tint = tint,
            modifier = iconModifier,
        )
        if (showRing) {
            CircularProgressIndicator(Modifier.size(ringSize), color = tint, strokeWidth = 2.dp)
        }
    }
}
