@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.retro99.reader.ui.bridge.pageColours
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.WebElementView
import com.retro99.base.ui.IntentDispatcher
import com.retro99.reader.ui.bridge.EpubReaderSettings
import com.retro99.reader.ui.bridge.WebEpubReaderBridge
import com.retro99.reader.ui.bridge.WebReaderView
import com.retro99.reader.ui.model.withoutOwnElement
import com.retro99.reader.ui.navigator.BookController
import com.retro99.server.api.InstallationDeviceIdentity
import org.koin.compose.koinInject
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_skip_to_controls

// Lock-screen and media keys (media-session.mjs) send what the reader's own buttons send.
private fun jsMediaDispatcher(callback: (String) -> Unit): Int =
    js("globalThis.parrotMedia ? globalThis.parrotMedia.setDispatcher(callback) : 0")
private fun jsMediaDropDispatcher(token: Int) { js("globalThis.parrotMedia && globalThis.parrotMedia.dropDispatcher(token)") }

private fun mediaKeyIntent(command: String): ReaderIntent? = when (command) {
    "toggle" -> ReaderIntent.TogglePlayback
    "skipBackward" -> ReaderIntent.SkipBackward()
    "skipForward" -> ReaderIntent.SkipForward()
    "previousChapter" -> ReaderIntent.GoToPreviousChapter
    "nextChapter" -> ReaderIntent.GoToNextChapter
    "previousChapterAndPlay" -> ReaderIntent.GoToPreviousChapterAndPlay
    "nextChapterAndPlay" -> ReaderIntent.GoToNextChapterAndPlay
    else -> null
}

// Spike: the iPhone reader view with the UIKit host swapped for an HTML host. The bridge hands
// back the element Readium's web navigator draws into.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun EpubReaderViewInternal(
    bookUuid: String,
    publicationState: PublicationState,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
    bookController: BookController,
    onNavigatorReady: (Boolean) -> Unit,
    modifier: Modifier,
) {
    val publication = publicationState.publication ?: return
    val deviceId = koinInject<InstallationDeviceIdentity>().getOrCreate().id
    var readerView by remember(bookUuid) { mutableStateOf<WebReaderView?>(null) }
    // "Match app" follows the app's theme: a dark app background means the dark page.
    val appIsDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    LaunchedEffect(publication) {
        if (readerView == null) {
            (publication.bridge as? WebEpubReaderBridge)?.appIsDark = appIsDark
            val settings = EpubReaderSettings.from(
                settings = publicationState.settings,
                // This browser's own place opens by progression: the saved element is read before the page has settled (QA-BUG-2720).
                initialPosition = publicationState.position?.withoutOwnElement(deviceId),
                customFonts = publicationState.customFonts,
                appDark = appIsDark,
            )
            readerView = publication.bridge.createReaderViewController(settings) as? WebReaderView
        }
    }

    LaunchedEffect(appIsDark) {
        bookController.setAppDark(appIsDark)
        val bridge = publication.bridge as? WebEpubReaderBridge ?: return@LaunchedEffect
        if (bridge.appIsDark == appIsDark) return@LaunchedEffect
        bridge.appIsDark = appIsDark
        if (readerView != null) bridge.setSettings(EpubReaderSettings.from(publicationState.settings, appDark = appIsDark))
    }

    // Unlike the iPhone view, this one does not close the controller when it leaves the screen:
    // it leaves whenever Display covers the reader, and a closed controller stops listening for
    // taps and positions. The page element and controller live until another book is opened.
    // shortcut: only while this view is on screen (Display covers it); then narration's keys go
    // to narration directly and read-aloud's do nothing. Register per reader screen if that matters.
    DisposableEffect(intentDispatcher) {
        val token = jsMediaDispatcher { command -> mediaKeyIntent(command)?.let { intentDispatcher(it) } }
        onDispose { jsMediaDropDispatcher(token) }
    }

    DisposableEffect(bookUuid) {
        onDispose {
            readerView = null
            (publication.bridge as? WebEpubReaderBridge)?.releaseInput()
        }
    }

    val current = readerView
    SideEffect { onNavigatorReady(current != null) }
    if (current != null) {
        // The page is an HTML element placed under the Compose canvas (see reader-glue.mjs), the
        // way iPhone places its native view. Clearing this rectangle lets it show through, and
        // everything Compose draws afterwards (bars, sheets, dialogs) lands on top of it.
        // The page takes real presses, and each one is copied to Compose first. When a copy
        // reaches this node, nothing of Compose's is under the pointer, and the page keeps it.
        val bridge = publication.bridge as? WebEpubReaderBridge
        val ownKeys = remember { FocusRequester() }
        val keys = LocalReaderPageFocus.current ?: ownKeys
        val inset = LocalReaderPageInset.current
        val marginVertical = publicationState.settings.marginVertical
        val pageColour = Color(("FF" + pageColours(EpubReaderSettings.from(publicationState.settings, appDark = appIsDark), appIsDark).first.drop(1)).toLong(16))
        LaunchedEffect(current) { keys.requestFocus() }
        val skipLabel = stringResource(StringRes.reader_skip_to_controls)
        LaunchedEffect(bridge, skipLabel) { bridge?.setSkipLabel(skipLabel) }
        key(bookUuid) {
            WebElementView(
                factory = { current.element },
                modifier = modifier
                    .fillMaxSize()
                    // Focus sits here, inside the shared reader's own focus node, so these keys are
                    // seen before its handler, which gives Page Up/Down the phone's volume-button
                    // meaning. A text field or a sheet takes the focus away, and nothing turns.
                    .focusRequester(keys)
                    .focusable()
                    .onKeyEvent { event ->
                        val turn = pageTurn(event) ?: return@onKeyEvent false
                        if (event.type == KeyEventType.KeyDown) intentDispatcher(turn)
                        true
                    }
                    .drawBehind {
                        // The shared reader paints the vertical margins around this view in its
                        // theme colour (Readium's on the phones); the web page has its own colour
                        // (pageColours), so paint the margins in that, or they show as strips. The
                        // page-turn buttons' lanes beside the page get it too, and on a wide window
                        // the top bar's band above and the footer line below, which have no colour of
                        // their own (ReaderWideTopBar.kt, ReaderScreen.kt WideFooter).
                        val margin = marginVertical.dp.toPx() + 80.dp.toPx()
                        drawRect(pageColour, Offset(0f, -margin), Size(size.width, size.height + 2 * margin))
                    }
                    // Before the padding: a press in the page-turn buttons' lanes, off the buttons,
                    // is the page's too, a tap beside it (reader-glue.mjs).
                    .pointerInput(bookUuid) {
                        awaitPointerEventScope {
                            while (true) {
                                // "Exit" arrives here when the pointer moves off the page onto a
                                // Compose control; that is not the page seeing the press.
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type != PointerEventType.Exit) bridge?.pageSawPointer()
                            }
                        }
                    }
                    .padding(inset)
                    .drawBehind { drawRect(Color.Transparent, blendMode = BlendMode.Clear) },
            )
        }
    }
}

internal fun jsRightToLeft(): Boolean = js("globalThis.parrotReader.rightToLeft()")

// The keys a desktop reader turns pages with. A browser gets no volume-button presses, so
// nothing here depends on that setting. Left and right go the way the pages lie: in a
// right-to-left book the next page is on the left (Readium's DirectionalNavigationAdapter).
internal fun pageTurn(event: KeyEvent): ReaderIntent? {
    if (event.isAltPressed || event.isCtrlPressed || event.isMetaPressed) return null
    return when (event.key) {
        Key.DirectionRight -> if (jsRightToLeft()) ReaderIntent.GoToPreviousPage else ReaderIntent.GoToNextPage
        Key.DirectionLeft -> if (jsRightToLeft()) ReaderIntent.GoToNextPage else ReaderIntent.GoToPreviousPage
        Key.DirectionDown, Key.PageDown -> ReaderIntent.GoToNextPage
        Key.DirectionUp, Key.PageUp -> ReaderIntent.GoToPreviousPage
        Key.Spacebar -> if (event.isShiftPressed) ReaderIntent.GoToPreviousPage else ReaderIntent.GoToNextPage
        else -> null
    }
}
