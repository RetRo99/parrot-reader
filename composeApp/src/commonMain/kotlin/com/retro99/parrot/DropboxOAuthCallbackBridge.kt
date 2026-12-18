package com.retro99.parrot

import com.retro99.server.dropbox.DropboxOAuthCallbackRegistry

/** Swift's way to the Dropbox sign-in callback (ContentView.handleOpenURL). */
object DropboxOAuthCallbackBridge {
    val shared = this

    fun handleRedirect(uri: String): Boolean = DropboxOAuthCallbackRegistry.shared.handleRedirect(uri)
}
