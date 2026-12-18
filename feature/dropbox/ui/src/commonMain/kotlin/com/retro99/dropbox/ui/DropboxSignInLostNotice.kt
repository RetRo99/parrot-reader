package com.retro99.dropbox.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.retro99.base.ui.compose.EmberSnackbarHost
import com.retro99.server.dropbox.DropboxOAuthCallbackRegistry
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.dropbox_sign_in_lost
import resources.translations.dropbox_try_again

/** Offers a fresh sign-in when Dropbox returns after Parrot has lost the pending sign-in. */
@Composable
fun DropboxSignInLostNotice(
    onRetry: () -> Unit,
    callbacks: DropboxOAuthCallbackRegistry = DropboxOAuthCallbackRegistry.shared,
    fallback: @Composable () -> Unit,
) {
    val host = remember { SnackbarHostState() }
    val message = stringResource(StringRes.dropbox_sign_in_lost)
    val retryLabel = stringResource(StringRes.dropbox_try_again)
    val retry by rememberUpdatedState(onRetry)
    LaunchedEffect(callbacks, host) {
        callbacks.lostSignIn.collect { lost ->
            if (lost && callbacks.takeLostSignIn()) {
                val result = host.showSnackbar(
                    message = message,
                    actionLabel = retryLabel,
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
                if (result == SnackbarResult.ActionPerformed) retry()
            }
        }
    }

    // Keep a pending reading-position retry available after Dropbox recovery.
    if (host.currentSnackbarData != null) {
        EmberSnackbarHost(host)
    } else {
        fallback()
    }
}
