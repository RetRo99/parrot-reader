@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.parrot.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.parrot.SyncTriggerBridge
import com.retro99.parrot.lifecycle.AppVisibilityReporter
import com.retro99.server.parrotcloud.ParrotCloudSyncAdapter
import com.retro99.statistics.domain.OpenReadingSession
import com.retro99.sync.data.SyncExecutionContextProvider
import com.retro99.sync.data.SyncExecutionResult
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncTriggerReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration.Companion.minutes

// The page's side of all of this is shell.js.
private fun jsLifecycle(onFront: () -> Unit, onAway: () -> Unit, onOnline: () -> Unit): Unit =
    js("globalThis.parrotShell.lifecycle(onFront, onAway, onOnline)")
private fun jsOnBack(goBack: () -> Unit): Unit = js("globalThis.parrotShell.onBack(goBack)")
private fun jsCanGoBack(can: Boolean): Unit = js("globalThis.parrotShell.canGoBack(can)")
private fun jsSetClosingPush(address: String?, headers: String?, body: String?): Unit =
    js("globalThis.parrotShell.closingPush = address ? { address, headers: JSON.parse(headers), body } : null")

/**
 * Tells the shared code when the app starts, comes to the front, goes away and regains its
 * network: what MainActivity's onStart, onResume, onStop and network callback do on Android.
 * Going away also keeps the open reader session (OpenReadingSession).
 */
fun startAppTriggers(visibility: AppVisibilityReporter, openReadingSession: OpenReadingSession) {
    visibility.onActivityStarted()
    SyncTriggerBridge.onStartup()
    jsLifecycle(
        onFront = {
            visibility.onActivityStarted()
            SyncTriggerBridge.onForeground()
        },
        onAway = {
            // Here, in the page's own event: a reload or a closed tab ends the page before the
            // reader would hear of it through Compose.
            openReadingSession.checkpoint()
            SyncTriggerBridge.onBackground()
            visibility.onActivityStopped(isChangingConfigurations = false, isFinishing = false)
        },
        onOnline = { SyncTriggerBridge.onConnectivityRestored() },
    )
}

/**
 * Asks for a sync when a book the server has never seen appears on the shelf (an import). The
 * server takes a book's file only after its row (BookFileTransferEngine.enqueueUploadLocked), so
 * until a sync the first "Add to Parrot Cloud" failed and the sheet closed with nothing sent.
 * Android gets that sync from onResume after the system file picker; a browser's file dialog
 * leaves the page in front, so nothing asked.
 */
fun syncNewBooks(library: LibraryBooksDatabase, sync: SyncRepository) {
    MainScope().launch {
        // The profile's database may not be open yet at start: look again shortly.
        library.observeLibraryBooks().retryWhen { _, _ -> delay(2_000); true }
            .map { books -> books.filter { it.remoteRevision == null && it.deletedAt == null }.map { it.libraryBookId }.toSet() }
            .distinctUntilChanged()
            .collect { unsent ->
                // Signed out or sync off, the shared code answers at once and sends nothing.
                if (unsent.isEmpty()) return@collect
                try {
                    sync.requestSync(SyncRequest(reason = SyncTriggerReason.LIFECYCLE))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    println("PARROTWEB sync of new books failed: ${e.message}")
                }
            }
    }
}

private class BrowserBack : NavigationEventInput() {
    override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) = jsCanGoBack(hasEnabledHandlers)
    fun back() = dispatchOnBackCompleted()
}

/** The app's Back, for the browser's Back on pages with addresses (SiteAddress.kt); null while none is set up. */
internal var browserBack: (() -> Unit)? = null

/** The browser's Back button as one more source of "back", beside the Escape key. Place next to App(). */
@Composable
fun BrowserBackButton() {
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher ?: return
    DisposableEffect(dispatcher) {
        val input = BrowserBack()
        jsOnBack { input.back() }
        browserBack = input::back
        dispatcher.addInput(input)
        onDispose {
            browserBack = null
            dispatcher.removeInput(input)
            jsCanGoBack(false)
        }
    }
}

/**
 * Keeps ready, in the page, the request that sends each book's newest reading place to Parrot
 * Cloud when the page closes (shell.js sends it from pagehide; a closing page cannot wait for the
 * database). Built again when a place changes, a sync ends, and every few minutes for a fresh
 * token; inside the engine's pinned context, so nothing is kept when signed out or sync is off.
 */
fun keepClosingPushReady(
    adapter: ParrotCloudSyncAdapter,
    context: SyncExecutionContextProvider,
    positions: PositionDatabase,
    sync: SyncRepository,
) {
    MainScope().launch {
        // The profile's database may not be open yet at start: look again shortly.
        val placeChanges = positions.observeAllPositions().retryWhen { _, _ -> delay(2_000); true }
        merge(placeChanges, sync.observeStatus(), flow { while (true) { emit(Unit); delay(5.minutes) } })
            .conflate()
            .collect {
                val ready = try {
                    (context.withPinnedContext { adapter.closingProgressPush(it.remoteAccountId) } as? SyncExecutionResult.Ready)?.value
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    println("PARROTWEB closing push not ready: ${e.message}")
                    null
                }
                jsSetClosingPush(
                    ready?.address,
                    ready?.headers?.let { headers -> JsonObject(headers.mapValues { JsonPrimitive(it.value) }).toString() },
                    ready?.body,
                )
            }
    }
}
