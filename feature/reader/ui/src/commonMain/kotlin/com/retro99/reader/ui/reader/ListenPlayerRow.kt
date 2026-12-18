package com.retro99.reader.ui.reader

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.clipFill
import com.retro99.books.domain.model.BookType
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.listen_dock_open

/** Shared primary controls for the reader dock and app player. */
@Composable
fun ListenPlayerRow(
    kind: BookType,
    title: String,
    state: String,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
    isEink: Boolean = Ember.style.isEink,
    playLabel: String = readAloudPlayPauseLabel(isPlaying, isLoading),
    announceState: Boolean = !isPlaying,
    failed: Boolean = false,
    verticalPadding: Dp = 6.dp,
    openFocus: FocusRequester? = null,
    openLabel: String = stringResource(StringRes.listen_dock_open),
    keepStateSeparatorsWithPreviousWord: Boolean = false,
    cover: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    softTransport: Boolean = false,
) {
    val colors = Ember.colors
    val controls = listenPlayerControls(kind, playLabel, openLabel, openFirst = softTransport)
    val transportFill = when {
        isEink && softTransport -> colors.surface
        isEink -> colors.ink
        softTransport -> colors.navActive
        else -> colors.accent
    }
    val transportInk = when {
        isEink && softTransport -> colors.ink
        isEink -> colors.surface
        softTransport -> colors.navActiveContent
        else -> colors.onAccent
    }
    val displayState = if (keepStateSeparatorsWithPreviousWord) state.replace(" · ", "\u00a0· ") else state
    val stateSemantics = if (displayState == state) Modifier else Modifier.semantics { text = AnnotatedString(state) }
    Row(
        modifier.fillMaxWidth().padding(start = 8.dp, top = verticalPadding, end = 4.dp, bottom = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        controls.forEach { control ->
            when (control.action) {
                ListenPlayerAction.Play -> {
                    IconButton(
                        onClick = onPlay,
                        modifier = Modifier
                            .size(if (softTransport) 48.dp else 52.dp)
                            .clipFill(transportFill, CircleShape)
                            .then(if (softTransport && isEink) Modifier.border(2.dp, colors.line, CircleShape) else Modifier),
                    ) {
                        ReadAloudPlayPauseContent(
                            isOn = isPlaying,
                            // E-ink: the words say "Starting…", no ring.
                            isBusy = isLoading && !isEink,
                            label = control.label,
                            tint = transportInk,
                            ringSize = 44.dp,
                        )
                    }
                }
                ListenPlayerAction.Open -> {
                    Row(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .then(openFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
                            .clickable(role = Role.Button, onClickLabel = control.label, onClick = onOpen)
                            // Keep title and state in the same focus target as the chevron.
                            .semantics(mergeDescendants = true) {
                                if (announceState) liveRegion = LiveRegionMode.Polite
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        cover?.invoke()
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                title,
                                color = colors.ink,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                displayState,
                                modifier = stateSemantics,
                                color = if (failed && !isEink) colors.error else colors.ink2,
                                fontSize = 13.sp,
                                fontWeight = if (failed && softTransport) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        // Preserve IconButton geometry without another input/focus target.
                        Box(Modifier.minimumInteractiveComponentSize().size(40.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.KeyboardArrowUp,
                                contentDescription = control.label,
                                tint = colors.ink2,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
        trailing?.invoke()
    }
}
