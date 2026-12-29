package com.retro99.base.ui.gesture

import androidx.compose.ui.Modifier

/**
 * Keeps Android's edge back gesture off this component, so a drag that starts at its far end moves it instead of
 * leaving the screen (QA-BUG-3380: the reader's progress slider). Other platforms have no such gesture: no change.
 */
expect fun Modifier.excludeFromSystemGestures(): Modifier
