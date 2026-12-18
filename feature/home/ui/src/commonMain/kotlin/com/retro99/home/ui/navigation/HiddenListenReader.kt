package com.retro99.home.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.retro99.reader.ui.reader.ListenTrouble
import com.retro99.reader.ui.reader.ReaderScreen

/**
 * Home's Listen icon (QA-BUG-0860, QA-BUG-0901): read aloud reads the page the reader loads, so the reader runs here,
 * behind Home's own screen, with no place in the back stack. It is no reader to the user (ReaderScreen's hiddenListen: no
 * Back handler, focus, system bars, TalkBack or recap). [viewModelStore] is the request's, kept by Home's view model so a
 * rotation keeps the reader and its voice; [onStarted] says the voice is on, [onTrouble] that the user must decide or
 * it failed (the visible reader then opens), and [onGone] that this composition left the screen.
 */
@Composable
internal fun HiddenListenReader(
    destination: HomeDestination.Reader,
    /** The Listen request's id: the owner of the voice this reader asks the engine for. */
    listenId: Long,
    viewModelStore: ViewModelStore,
    onStarted: () -> Unit,
    onTrouble: (ListenTrouble) -> Unit,
    onGone: () -> Unit,
) {
    val owner = remember(viewModelStore) { object : ViewModelStoreOwner { override val viewModelStore = viewModelStore } }
    DisposableEffect(owner) { onDispose(onGone) }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        ReaderScreen(
            serverId = destination.serverId,
            bookUuid = destination.bookUuid,
            bookType = destination.bookType,
            // What the visible path passes, so the open is the same and the continue-reading operation completes (item 4).
            readerOpenEntryPoint = destination.readerOpenEntryPoint,
            readerOpenCorrelationId = destination.readerOpenCorrelationId,
            linkedResumeResolved = destination.linkedResumeResolved,
            listenMode = true,
            listenWithDeviceVoice = destination.listenWithDeviceVoice,
            hiddenListen = true,
            listenOwner = listenId,
            onListenTrouble = onTrouble,
            onClose = { onStarted() },
            onSettingsClick = {},
        )
    }
}
