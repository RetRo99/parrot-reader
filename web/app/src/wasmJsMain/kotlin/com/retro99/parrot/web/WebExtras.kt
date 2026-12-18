package com.retro99.parrot.web

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.parrot.appEmberMode

/**
 * The web app's own parts around the shared App(): the Offline bar above it, and over it the
 * dropped-books panel (DropToAdd.kt); the install card is SiteFrame's. In the theme
 * App() picks, the same way.
 */
@Composable
fun WebExtras(content: @Composable () -> Unit) {
    ParrotTheme(mode = appEmberMode()) {
        Column(Modifier.fillMaxSize()) {
            OfflineBar()
            Box(Modifier.weight(1f)) {
                content()
                DropToAdd()
            }
        }
    }
}
