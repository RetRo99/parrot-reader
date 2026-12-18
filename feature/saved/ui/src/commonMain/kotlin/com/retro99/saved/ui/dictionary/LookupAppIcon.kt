package com.retro99.saved.ui.dictionary

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** The launcher icon of the app a lookup target id names, or a neutral mark where the platform has none. Decorative. */
@Composable
internal expect fun LookupAppIcon(targetId: String, modifier: Modifier = Modifier)
