package com.retro99.reader.ui.reader

import android.view.View
import org.koin.mp.KoinPlatform
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import com.retro99.base.ui.compose.Ember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.retro99.base.bundledReaderFonts
import com.retro99.base.ui.IntentDispatcher
import com.retro99.reader.ui.navigator.AndroidBookController
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.FixedLayoutPageFit
import com.retro99.reader.ui.navigator.ReaderOpenTarget
import com.retro99.reader.ui.navigator.SentenceTapJsInterface
import com.retro99.reader.ui.navigator.SavedHighlightStyle
import com.retro99.reader.ui.navigator.fixedLayoutSpread
import com.retro99.reader.ui.navigator.reflowColumns
import com.retro99.reader.ui.navigator.readiumCssFor
import com.retro99.base.ui.compose.windowSize
import com.retro99.reader.ui.navigator.openTarget
import com.retro99.reader.ui.navigator.readingOrderHrefs
import com.retro99.reader.ui.navigator.toAndroidLocator
import com.retro99.reader.ui.navigator.toEpubPreferences
import com.retro99.reader.ui.publication.PublicationState
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import android.content.Intent
import androidx.core.net.toUri
import com.retro99.reader.ui.navigator.externalLinkTarget
import org.readium.r2.navigator.HyperlinkNavigator
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.navigator.epub.css.FontStyle
import org.readium.r2.navigator.epub.css.FontWeight
import org.readium.r2.navigator.html.HtmlDecorationTemplate
import org.readium.r2.navigator.html.HtmlDecorationTemplates
import org.readium.r2.navigator.html.toCss
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.toUrl
import java.io.File
import kotlin.math.abs

private const val NAVIGATOR_FRAGMENT_TAG_PREFIX = "epub_navigator_"

/**
 * Android implementation of EPUB reader using Readium's EpubNavigatorFragment.
 */
@OptIn(ExperimentalReadiumApi::class)
@Composable
internal actual fun EpubReaderViewInternal(
    bookUuid: String,
    publicationState: PublicationState,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
    bookController: BookController,
    onNavigatorReady: (Boolean) -> Unit,
    modifier: Modifier,
) {
    SideEffect { onNavigatorReady(true) }
    val context = LocalContext.current
    val activity = context as? FragmentActivity ?: run {
        ReaderErrorView(message = "Error: Activity is not a FragmentActivity", modifier = modifier)
        return
    }

    // Use book-specific tag to avoid conflicts when switching between books
    val navigatorFragmentTag = remember(bookUuid) { "$NAVIGATOR_FRAGMENT_TAG_PREFIX$bookUuid" }

    val publication = publicationState.publication ?: return
    val readiumPublication = publication.publication

    val navigatorController = bookController as? AndroidBookController
    if (readiumPublication.conformsTo(Publication.Profile.PDF)) {
        PdfReaderView(bookUuid, activity, publicationState, navigatorController, modifier)
        return
    }
    val customFontsKey = publicationState.customFonts.joinToString(separator = "|") {
        "${it.id}:${it.filePath}"
    }
    var appliedCustomFontsKey by remember(bookUuid) { mutableStateOf<String?>(null) }

    // Observe permission denied dialog state
//    val showPermissionDeniedDialog by navigatorController?.showPermissionDeniedDialog
//        ?.collectAsState(initial = false)
//        ?: remember { mutableStateOf(false) }
//    val showPermissionRationale by navigatorController?.showPermissionRationale
//        ?.collectAsState(initial = false)
//        ?: remember { mutableStateOf(false) }
//    val openAppSettings = rememberOpenAppSettings()

//    ObservePermissionDeniedDialog(
//        navigator = navigatorController,
//        showDialog = showPermissionDeniedDialog,
//        showRationale = showPermissionRationale,
//        onOpenSettings = openAppSettings,
//        onTryAgain = {
//            // User wants to try again - trigger play which will re-request permission
//            navigatorController?.playAudio()
//        },
//        onDismiss = { /* Dialog dismissed without opening settings */ },
//    )

    // Two pages or one for a fixed-layout book; follows rotation, a foldable opening and a resized
    // window. Null for a reflowable book, whose preferences stay as they were.
    val appDark = Ember.colors.bg.luminance() < 0.5f
    LaunchedEffect(navigatorController, appDark) { navigatorController?.setAppDark(appDark) }
    val eink = Ember.style.isEink
    LaunchedEffect(navigatorController, eink) { navigatorController?.setEink(eink) }
    val spread = readiumPublication.fixedLayoutSpread(publicationState.settings.pagesPerScreen, windowSize())
    LaunchedEffect(navigatorController, spread) {
        navigatorController?.setSpread(spread, publicationState.settings)
    }
    // Two pages or one for a reflowable book: Pages on screen, or Auto by the window's width.
    val columns = readiumPublication.reflowColumns(publicationState.settings.pagesPerScreen, windowSize())
    LaunchedEffect(navigatorController, columns) {
        navigatorController?.setColumns(columns, publicationState.settings)
    }

    val navigatorFactory = remember(readiumPublication) {
        EpubNavigatorFactory(readiumPublication)
    }

    // Create navigator configuration with JavaScript interface for tap detection
    // Native code handles double-tap detection timing for consistent behavior
    // Use custom decoration templates that respect the user's alpha choice from the color picker
    // (Readium's default templates override alpha with 0.3, ignoring the user's selection)
    val navigatorConfiguration = remember(navigatorController, customFontsKey) {
        EpubNavigatorFragment.Configuration(
            decorationTemplates = createUserAlphaDecorationTemplates(),
            // Our own toolbar replaces the system text-selection menu.
            selectionActionModeCallback = navigatorController?.selectionActionModeCallback,
        ).apply {
            registerBundledFonts()
            registerCustomFonts(publicationState)
            // Register JavaScript interface for tap detection on sentences
            // Double-tap detection is handled natively in AndroidBookController
            navigatorController?.let { controller ->
                registerJavascriptInterface("SentenceTap") { _ ->
                    SentenceTapJsInterface(controller::onSentenceTap)
                }
            }
        }
    }

    val containerId = remember { View.generateViewId() }

    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()

    // Use lifecycle observer to properly clean up the fragment.
    // We remove the fragment during ON_DESTROY to clean up resources while keeping
    // the fragment visible during lock/unlock (ON_STOP/ON_START cycles).
    DisposableEffect(bookUuid, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) {
                // Release media overlay player resources
                navigatorController?.close()
                val existingFragment = activity.supportFragmentManager
                    .findFragmentByTag(navigatorFragmentTag)
                if (existingFragment != null) {
                    // Use commitNow to ensure the fragment is removed synchronously
                    // before onSaveInstanceState is called
                    activity.supportFragmentManager.commitNow(allowStateLoss = true) {
                        remove(existingFragment)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // Also clean up on dispose in case ON_STOP wasn't called
            navigatorController?.close()
            val existingFragment = activity.supportFragmentManager
                .findFragmentByTag(navigatorFragmentTag)
            if (existingFragment != null) {
                activity.supportFragmentManager.commit(allowStateLoss = true) {
                    remove(existingFragment)
                }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
    AndroidView(
        modifier = Modifier.fillMaxSize().pointerInput(navigatorController) {
            // Watches, consumes nothing: the navigator turns pages and follows links on its own.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val startPage = navigatorController?.touchStartPage()
                var end = down.position
                var multiplePointers = false
                var moved = false
                var recordedOrigin = down.position
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { it.id != down.id && (it.pressed || it.previousPressed) }) {
                        multiplePointers = true
                    }
                    event.changes.firstOrNull { it.id == down.id }?.let { end = it.position }
                    val sinceDown = end - down.position
                    if (abs(sinceDown.x) >= viewConfiguration.touchSlop || abs(sinceDown.y) >= viewConfiguration.touchSlop) moved = true
                    if (!multiplePointers) {
                        val motion = end - recordedOrigin
                        if (navigatorController?.observeRecordedPageMotion(motion.x, motion.y, viewConfiguration.touchSlop) == true) {
                            recordedOrigin = end
                        }
                    }
                } while (event.changes.any { it.pressed })
                val delta = end - down.position
                val horizontalSwipe = !multiplePointers &&
                    abs(delta.x) >= viewConfiguration.touchSlop && abs(delta.x) > abs(delta.y)
                navigatorController?.pageTouched(horizontalSwipe, moved || multiplePointers, startPage)
            }
        },
        factory = { ctx ->
            FragmentContainerView(ctx).apply {
                id = containerId
                // PostHog's session replay blanks any view with this tag: the page is the book's text.
                tag = SESSION_REPLAY_NO_CAPTURE_TAG
                addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                    val was = (oldRight - oldLeft) to (oldBottom - oldTop)
                    if (was.first > 0 && was.second > 0 && was != (right - left) to (bottom - top)) {
                        navigatorController?.keepPlaceOnResize()
                    }
                }
            }
        },
        update = { containerView ->
            val fragmentManager = activity.supportFragmentManager
            // Reading the lifecycle state makes this block run again when the activity starts: a reader
            // composed while it was stopped (an open-with sent to a locked phone) skipped adding its
            // fragment below and was otherwise never updated again, leaving an empty page.
            if (!lifecycleState.isAtLeast(Lifecycle.State.CREATED) ||
                fragmentManager.isStateSaved || activity.isFinishing || activity.isDestroyed
            ) {
                return@AndroidView
            }

            // Only add fragment if it doesn't exist for THIS book
            var existingFragment = fragmentManager.findFragmentByTag(navigatorFragmentTag)
                    as? EpubNavigatorFragment
            if (existingFragment != null && appliedCustomFontsKey != customFontsKey) {
                navigatorController?.close()
                fragmentManager.commitNow(allowStateLoss = true) {
                    remove(existingFragment)
                }
                existingFragment = null
            }
            var openAtProgression: Double? = null
            if (existingFragment == null) {
                // Use current settings and position from PublicationState
                // This ensures the fragment is created with up-to-date values on rotation.
                // A stored href this publication doesn't have (e.g. an Audiobookshelf CFI)
                // opens at its total progression once the navigator is ready, not at the start.
                val position = publicationState.position
                val openTarget = position?.openTarget(readiumPublication.readingOrderHrefs())
                val initialLocator = position
                    ?.takeIf { _ -> openTarget == ReaderOpenTarget.Locator }
                    ?.let { place -> navigatorController?.run { lastShownAt(place) ?: openingLocator(place) } ?: place.toAndroidLocator() }
                android.util.Log.d("ParrotReaderPosition", "open target=$openTarget place=${position?.href} order=${readiumPublication.readingOrderHrefs().size} first=${readiumPublication.readingOrderHrefs().firstOrNull()} ")
                android.util.Log.d("ParrotReaderPosition", "open href=${initialLocator?.href} fragments=${initialLocator?.locations?.fragments}")
                openAtProgression = (openTarget as? ReaderOpenTarget.TotalProgression)?.progression
                // Set at creation only: a window that changes later keeps these until the reader is rebuilt.
                navigatorConfiguration.readiumCssRsProperties = readiumCssFor(columns)
                fragmentManager.fragmentFactory = navigatorFactory.createFragmentFactory(
                    initialLocator = initialLocator,
                    initialPreferences = publicationState.settings.toEpubPreferences(spread, columns, appDark, eink),
                    listener = object : EpubNavigatorFragment.Listener {
                        // Readium does nothing for either without a listener (QA-BUG-0173, QA-BUG-0172).
                        override fun onExternalLinkActivated(url: AbsoluteUrl) {
                            val target = externalLinkTarget(url.toString()) ?: return
                            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, target.toUri())) }
                        }

                        override fun shouldFollowInternalLink(link: Link, context: HyperlinkNavigator.LinkContext?): Boolean =
                            navigatorController?.followsInternalLink(link) ?: true
                    },
                    configuration = navigatorConfiguration,
                )

                // Use commitNow to make the transaction synchronous
                // This ensures the fragment is immediately available after this call
                fragmentManager.commitNow(allowStateLoss = true) {
                    add(
                        containerView.id,
                        EpubNavigatorFragment::class.java,
                        null,
                        navigatorFragmentTag,
                    )
                }
                if (readiumPublication.metadata.layout == Layout.FIXED) {
                    fragmentManager.findFragmentByTag(navigatorFragmentTag)
                        ?.childFragmentManager?.registerFragmentLifecycleCallbacks(FixedLayoutPageFit, false)
                }
                appliedCustomFontsKey = customFontsKey
            }

            // Create navigator controller if needed
            val navigatorFragment = (existingFragment
                ?: fragmentManager.findFragmentByTag(navigatorFragmentTag))
                    as? EpubNavigatorFragment

            navigatorFragment?.let {
                navigatorController?.init(
                    navigator = it,
                    publication = readiumPublication,
                    hasMediaOverlays = publication.hasMediaOverlays,
                )
                openAtProgression?.let { progression ->
                    navigatorController?.goToTotalProgressionLater(progression)
                }
            }
        },
    )
    val testHook = remember { KoinPlatform.getKoinOrNull()?.getOrNull<ReaderPageTestHook>() }
    if (testHook != null && navigatorController != null) testHook.Overlay(navigatorController::highlightBoxesOnScreen)
    }
}

/**
 * Drawn over the reader's page in debug builds only: androidApp's debug Koin module binds one (its read aloud highlight
 * hook for Maestro, which cannot see the page's DOM); release binds none, so no hook is compiled into a release app.
 */
interface ReaderPageTestHook {
    @Composable
    fun Overlay(highlightBoxesOnScreen: suspend () -> Int)
}

@OptIn(ExperimentalReadiumApi::class)
internal fun EpubNavigatorFragment.Configuration.registerBundledFonts() {
    servedAssets += "reader-fonts/.*"
    bundledReaderFonts.forEach { font ->
        addFontFamilyDeclaration(FontFamily(font.cssFamily)) {
            addFontFace {
                addSource(assetPath(font.file), preload = true)
                setFontStyle(FontStyle.NORMAL)
                // A variable file draws real bold only when its face claims the weight range.
                font.weights?.let { setFontWeight(it) } ?: setFontWeight(FontWeight.NORMAL)
            }
            font.boldFile?.let { bold ->
                addFontFace {
                    addSource(assetPath(bold), preload = true)
                    setFontStyle(FontStyle.NORMAL)
                    setFontWeight(FontWeight.BOLD)
                }
            }
        }
    }
}

@OptIn(ExperimentalReadiumApi::class)
private fun EpubNavigatorFragment.Configuration.registerCustomFonts(
    publicationState: PublicationState,
) {
    publicationState.customFonts.forEach { font ->
        val fontUrl = File(font.filePath).toUrl(isDirectory = false)
        addFontFamilyDeclaration(FontFamily(font.cssFamily)) {
            addFontFace {
                addSource(fontUrl, preload = true)
                setFontStyle(FontStyle.NORMAL)
                setFontWeight(FontWeight.NORMAL)
            }
        }
    }
}

/** Android's copy of a bundled font file, under assets/. */
internal fun assetPath(file: String) = "reader-fonts/bundled/$file"

/**
 * Creates decoration templates that respect the user's alpha choice from the color picker.
 *
 * Readium's default templates use `alpha = 0.3` which overrides any alpha value set in the
 * decoration's tint color. This function creates custom templates that use `toCss()` without
 * an alpha override, so the alpha from the color itself is used.
 */
internal fun createUserAlphaDecorationTemplates(): HtmlDecorationTemplates {
    val defaultTint = android.graphics.Color.YELLOW
    val lineWeight = 2
    val cornerRadius = 3

    return HtmlDecorationTemplates {
        set(SavedHighlightStyle::class, SavedHighlightStyle.template())
        set(
            Decoration.Style.Highlight::class,
            createHighlightTemplate(defaultTint, lineWeight, cornerRadius)
        )
        set(
            Decoration.Style.Underline::class,
            createUnderlineTemplate(defaultTint, lineWeight, cornerRadius)
        )
    }
}

private var classNamesId = 0
private fun createUniqueClassName(key: String): String = "r2-$key-${++classNamesId}"

/**
 * Creates a highlight template that uses the color's own alpha value.
 * This template only renders a background highlight, no underline.
 */
private fun createHighlightTemplate(
    defaultTint: Int,
    lineWeight: Int,
    cornerRadius: Int,
): HtmlDecorationTemplate {
    val className = createUniqueClassName("highlight")

    return HtmlDecorationTemplate(
        layout = HtmlDecorationTemplate.Layout.BOXES,
        element = { decoration ->
            val tint = (decoration.style as? Decoration.Style.Tinted)?.tint ?: defaultTint
            val css = buildString {
                // Use toCss() without alpha parameter to respect the color's own alpha
                append("background-color: ${tint.toCss()} !important;")
            }
            """<div class="$className" style="$css"/>"""
        },
        stylesheet = createHighlightStylesheet(className, cornerRadius)
    )
}

/**
 * Creates an underline template that uses the color's own alpha value.
 *
 * Unlike the highlight template, we set the border-color directly in the inline style
 * to ensure it overrides any CSS rules that might set a default color (e.g., white in dark theme).
 * Inline styles have the highest specificity, so this ensures the user's color is always used.
 */
private fun createUnderlineTemplate(
    defaultTint: Int,
    lineWeight: Int,
    cornerRadius: Int,
): HtmlDecorationTemplate {
    val className = createUniqueClassName("underline")

    return HtmlDecorationTemplate(
        layout = HtmlDecorationTemplate.Layout.BOXES,
        element = { decoration ->
            val tint = (decoration.style as? Decoration.Style.Tinted)?.tint ?: defaultTint
            val isActive = (decoration.style as? Decoration.Style.Activable)?.isActive ?: false
            val colorCss = tint.toCss()
            val css = buildString {
                if (isActive) {
                    // Use toCss() without alpha parameter to respect the color's own alpha
                    append("background-color: $colorCss !important;")
                }
                // Set border-color directly in inline style to override any CSS rules
                // (including Readium's dark theme CSS that might set border to white)
                append("border-color: $colorCss !important;")
            }
            """<div class="$className" style="$css"/>"""
        },
        stylesheet = createUnderlineStylesheet(className, lineWeight, cornerRadius)
    )
}

/**
 * Creates a stylesheet for highlight decorations.
 * Only includes background styling, no border/underline.
 */
private fun createHighlightStylesheet(
    className: String,
    cornerRadius: Int,
): String = """
    .$className {
        margin: 0px -1px 0 0;
        padding: 0 2px 0px 0;
        border-radius: ${cornerRadius}px;
        box-sizing: border-box;
    }
"""

/**
 * Creates a stylesheet for underline decorations.
 * The border-color is set directly in the inline style (not via CSS variable)
 * to ensure it overrides any CSS rules that might set a default color in dark theme.
 */
private fun createUnderlineStylesheet(
    className: String,
    lineWeight: Int,
    cornerRadius: Int,
): String = """
    .$className {
        margin: 0px -1px 0 0;
        padding: 0 2px 0px 0;
        border-radius: ${cornerRadius}px;
        box-sizing: border-box;
        /* border-color is set in inline style to override dark theme CSS */
        border-width: 0;
        border-style: solid;
    }

    /* Horizontal (default) */
    [data-writing-mode="horizontal-tb"].$className {
        border-bottom-width: ${lineWeight}px;
    }

    /* Vertical right-to-left */
    [data-writing-mode="vertical-rl"].$className,
    [data-writing-mode="sideways-rl"].$className {
        border-left-width: ${lineWeight}px;
    }

    /* Vertical left-to-right */
    [data-writing-mode="vertical-lr"].$className,
    [data-writing-mode="sideways-lr"].$className {
        border-right-width: ${lineWeight}px;
    }
"""

internal const val SESSION_REPLAY_NO_CAPTURE_TAG = "ph-no-capture"
