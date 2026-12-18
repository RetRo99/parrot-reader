package com.retro99.saved.ui.dictionary

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.retro99.base.ui.compose.Ember

@Composable
internal actual fun LookupAppIcon(targetId: String, modifier: Modifier) {
    Icon(Icons.Default.Search, null, tint = Ember.colors.ink2, modifier = modifier)
}
