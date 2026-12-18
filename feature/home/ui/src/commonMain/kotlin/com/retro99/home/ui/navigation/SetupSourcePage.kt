package com.retro99.home.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.retro99.base.server.ServerType
import com.retro99.catalogue.ui.sources.CatalogueStandaloneAddScreen
import com.retro99.dropbox.ui.DropboxFlow
import com.retro99.onboarding.domain.SetupSource

/**
 * The connect screen of a catalogue or Dropbox source, shown over setup step 2 (the server sources use the app's login). [onClose]
 * returns to step 2, however the screen was left (back, or a finished connect): step 2 shows the sources connected now, so a signed-in
 * Dropbox whose folder picker was backed out of still shows.
 */
@Composable
fun SetupSourcePage(source: SetupSource, onClose: () -> Unit, modifier: Modifier = Modifier) {
    when (source) {
        SetupSource.Dropbox -> DropboxFlow(onClose = onClose, onFinished = onClose, modifier = modifier)
        SetupSource.Opds -> CatalogueStandaloneAddScreen(onBack = onClose, onCatalogueAdded = { onClose() }, modifier = modifier, kind = ServerType.Opds)
        else -> onClose() // a server source opens the login, never this page
    }
}
