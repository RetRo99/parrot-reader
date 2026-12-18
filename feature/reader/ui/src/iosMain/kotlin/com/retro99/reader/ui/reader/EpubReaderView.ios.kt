package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitViewController
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.reflowPagesOnScreen
import com.retro99.base.ui.compose.windowSize
import com.retro99.reader.ui.bridge.EpubReaderSettings
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.IosBookController
import com.retro99.reader.ui.navigator.ReaderOpenTarget
import com.retro99.reader.ui.navigator.openTarget
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.publication.PublicationState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.delay
import platform.UIKit.UIViewController

/**
 * iOS implementation of EPUB reader using Readium Swift via bridge.
 *
 * Note: Audio playback is now managed by the ViewModel via AudioController,
 * which is created as a Koin Factory with EpubPublication as a parameter.
 * The AudioController initializes media overlays in its init block.
 */
@OptIn(ExperimentalForeignApi::class)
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
    val navigator = bookController as? IosBookController

    // Note: Double-tap events are handled by ReaderSyncCoordinator, not the View

    // Key the state by bookUuid to ensure it persists across recompositions
    // but resets when opening a different book
    var readerViewController by remember(bookUuid) { mutableStateOf<UIViewController?>(null) }

    // Two pages or one for a reflowable book: Pages on screen, or Auto by the window's width.
    // The Swift bridge hands it to Readium as the column count (fixed layout and PDFs ignore it).
    val pages = reflowPagesOnScreen(publicationState.settings.pagesPerScreen, windowSize())
    LaunchedEffect(navigator, pages) { navigator?.setPagesShown(pages, publicationState.settings) }
    // The window can change while the book opens: the reader is made with the count shown now.
    val pagesNow by rememberUpdatedState(pages)
    val appDark = Ember.colors.bg.luminance() < 0.5f
    val appEink = Ember.style.isEink
    val appDarkNow by rememberUpdatedState(appDark)
    val appEinkNow by rememberUpdatedState(appEink)
    LaunchedEffect(navigator, appDark, appEink) { navigator?.setAppAppearance(appDark, appEink) }

    // Create the reader view controller when the publication is ready
    // Use current settings and position from PublicationState for up-to-date values on recreation
    LaunchedEffect(publication, navigator) {
        // Try to create the view controller, retrying if needed
        var attempts = 0
        while (readerViewController == null && attempts < 10) {
            val settings = EpubReaderSettings.from(
                settings = publicationState.settings,
                initialPosition = publicationState.position?.let { position ->
                    // A PDF opens at the saved page, whichever platform saved it.
                    val pages = publication.bridge.pdfPageCount()
                    if (pages > 0) return@let position.copy(position = PdfPosition.page(position.position, position.totalProgression, pages))
                    // A stored href this book does not have opens at its share of the book: an empty href asks Swift for that.
                    when (position.openTarget(publication.bridge.searchReadingOrder())) {
                        ReaderOpenTarget.Locator -> position
                        is ReaderOpenTarget.TotalProgression -> position.copy(href = "")
                        ReaderOpenTarget.Start -> null
                    }
                },
                customFonts = publicationState.customFonts,
                appDark = appDarkNow,
                appEink = appEinkNow,
            ).copy(pagesPerScreen = pagesNow)

            val viewController = publication.bridge.createReaderViewController(settings = settings) as? UIViewController

            if (viewController != null) {
                readerViewController = viewController
                // Display's Settings screen disposed the last one: the new one opens at the saved
                // fraction, so go back to the words the reader was reading (none on a first open).
                navigator?.keepPlace()
                // Note: Media overlays are now initialized by IosAudioController in its init block
                // when it's created by the ViewModel after the publication is opened
            } else {
                attempts++
                delay(100) // Wait a bit before retrying
            }
        }
    }

    // Note: Audio playback state observation and permission dialogs are now handled
    // by the ViewModel via the AudioController. iOS doesn't require notification
    // permission for audio playback, so permission dialogs are not needed here.

    DisposableEffect(bookUuid) {
        onDispose {
            // Not closing the controller: Display's Settings screen disposes this view while the
            // ViewModel keeps the controller, and a closed one is deaf to taps and places on return.
            // ReaderScopeLease closes it when the reader really ends.
            readerViewController = null
        }
    }

    val currentViewController = readerViewController
    SideEffect { onNavigatorReady(currentViewController != null) }
    if (currentViewController != null) {
        // Use key to force recreation when bookUuid changes
        // This ensures a fresh UIKitViewController is created for each book
        key(bookUuid) {
            UIKitViewController(
                factory = { currentViewController },
                modifier = modifier.fillMaxSize(),
                update = { viewController ->
                    // Force the view to layout within its parent bounds
                    viewController.view.setNeedsLayout()
                    viewController.view.layoutIfNeeded()
                },
                properties = UIKitInteropProperties(
                    isInteractive = true,
                    isNativeAccessibilityEnabled = true,
                ),
            )
        }
    }
}
