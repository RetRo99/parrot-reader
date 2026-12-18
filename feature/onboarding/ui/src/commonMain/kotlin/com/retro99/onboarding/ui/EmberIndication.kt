package com.retro99.onboarding.ui

import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.runtime.Composable
import com.retro99.base.ui.compose.Ember

/** The default ripple, except in E-ink: no motion there (spec 5). Reduced motion has no switch in the app yet. */
@Composable
fun emberIndication(): Indication? = if (Ember.style.animations) LocalIndication.current else null
