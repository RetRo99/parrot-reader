package com.retro99.base.ui.replay

import androidx.compose.ui.Modifier
import com.posthog.android.replay.PostHogMaskModifier

actual fun Modifier.noSessionReplay(): Modifier = with(PostHogMaskModifier) { postHogMask() }
