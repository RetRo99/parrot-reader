package com.retro99.base.ui.replay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

/**
 * True under a screen whose windows must never be in a session recording (the reader and the audiobook player). A sheet or
 * dialog is a window of its own, so a mask on the screen under it does not reach it: [EmberBottomSheet][com.retro99.base.ui.compose.EmberBottomSheet]
 * and [EmberDialog][com.retro99.base.ui.compose.EmberDialog] read this and mask their own root.
 */
val LocalReplayHidesWindows = compositionLocalOf { false }

/** [noSessionReplay] when [LocalReplayHidesWindows] is on, nothing otherwise. */
@Composable
fun Modifier.noSessionReplayInReader(): Modifier = if (LocalReplayHidesWindows.current) noSessionReplay() else this
