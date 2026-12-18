package com.retro99.base.ui.testing

import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalColumnAlignment
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.SiteColumnAlignment
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.compose.ui.platform.WindowRecomposerFactory
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.captureScreenRoboImage
import android.content.ComponentName
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import java.time.Duration
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import kotlinx.coroutines.awaitCancellation

/**
 * One window size and theme of the wide-layout screenshot tests (docs/wide-layout-plan.txt 3c).
 * Night at every width, Day at phone upright only.
 */
enum class Shot(val width: String, val mode: EmberMode, val qualifiers: String) {
    PhoneNight("phone", EmberMode.Night, "w411dp-h891dp-port-xxhdpi"),
    PhoneDay("phone", EmberMode.Day, "w411dp-h891dp-port-xxhdpi"),
    PhoneLandNight("phoneLand", EmberMode.Night, "w832dp-h384dp-land-xxhdpi"),
    TabletNight("tablet", EmberMode.Night, "w800dp-h1280dp-port-xhdpi"),
    DesktopNight("desktop", EmberMode.Night, "w1440dp-h900dp-land-mdpi"),
    ;

    /** Renders [content] in a window of this size and theme and compares the whole screen. */
    fun capture(screen: String, mode: EmberMode = this.mode, page: Boolean = true, content: @Composable () -> Unit) =
        captureWindow(screen, width, qualifiers, mode, page, content)

    /** Sets this window size; call before an activity starts. */
    fun prepare() = prepareWindow(qualifiers)

    /**
     * As [capture], in a compose rule's activity ([prepare] called before the rule starts): the
     * player's endless animations never let a plain activity go idle; the rule's clock does.
     */
    fun capture(rule: AndroidComposeTestRule<*, ComponentActivity>, screen: String, content: @Composable () -> Unit) {
        rule.activity.actionBar?.hide()
        rule.setContent { Frame(mode, content) }
        rule.waitForIdle()
        captureScreenRoboImage("src/androidHostTest/screenshots/${screen}_${width}_${mode.name.lowercase()}.png")
    }
}

/** Captures an inventory surface during the gallery run, outside the committed reference set. */
fun captureGallery(id: String, shot: Shot = Shot.PhoneDay, content: @Composable () -> Unit) {
    if (System.getProperty("roborazzi.test.record") == "true" &&
        System.getProperty("roborazzi.record.filePathStrategy") == "relativePathFromRoborazziContextOutputDirectory"
    ) {
        shot.capture("Gallery-$id", content = content)
    }
}

/**
 * [Shot.capture] for a window size only one module needs; [width] names it in the image file.
 * Saves `src/androidHostTest/screenshots/<screen>_<width>_<mode>.png` of the calling module.
 */
@OptIn(InternalComposeUiApi::class)
fun captureWindow(screen: String, width: String, qualifiers: String, mode: EmberMode, page: Boolean = true, content: @Composable () -> Unit) {
    // Every desktop page must also sit on web's site column; `page = false` for what web never shows under its header.
    if (width == Shot.DesktopNight.width && page) checkOnSiteColumn(screen, mode, content)
    // Popup polls its position with withInfiniteAnimationFrameNanos on every frame, forever. Under
    // Robolectric that keeps the main looper from going idle, and captureScreenRoboImage waited
    // minutes for idle. A still picture needs no infinite frames, so here they just wait.
    WindowRecomposerPolicy.withFactory(StillWindowRecomposer) { captureNow(screen, width, qualifiers, mode, content) }
}

private fun captureNow(screen: String, width: String, qualifiers: String, mode: EmberMode, content: @Composable () -> Unit) {
    prepareWindow(qualifiers)
    ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
        scenario.onActivity { activity ->
            activity.actionBar?.hide() // the app's own theme has no action bar
            activity.setContent { Frame(mode, content) }
        }
        val name = "${screen}_${width}_${mode.name.lowercase()}"
        val started = System.nanoTime()
        captureScreenRoboImage("src/androidHostTest/screenshots/$name.png")
        // A frame loop that never lets the looper idle made one capture take minutes (2026-10-15).
        val seconds = (System.nanoTime() - started) / 1_000_000_000
        check(seconds < CAPTURE_LIMIT_SECONDS) { "$name took $seconds s to capture, limit $CAPTURE_LIMIT_SECONDS s" }
    }
}

internal fun prepareWindow(qualifiers: String) {
    RuntimeEnvironment.setQualifiers(qualifiers)
    val app = RuntimeEnvironment.getApplication()
    shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
}

/** The theme and window width class every shot renders in; also for tests that check without capturing. */
@Composable
fun Frame(mode: EmberMode, content: @Composable () -> Unit) {
    ParrotTheme(mode) {
        // Measured as App() measures the window, so screens see the width class.
        ProvideWindowWidthClass {
            // The app's screens sit on the theme background (HomeNavigation's Scaffold).
            Box(Modifier.fillMaxSize().background(Ember.colors.bg)) { content() }
        }
    }
}

private const val CAPTURE_LIMIT_SECONDS = 60L

/**
 * Web draws shared pages as wide as the window, inside a centred site column (web/app SiteFrame.kt).
 * A page lines up with the header only through centredMaxWidth, siteColumn, CentredPage or
 * LocalColumnAlignment; one that skips them sits at the window's edge (2026-11-03: Connect Dropbox's
 * body at the window's left edge under its title). Renders [content] at desktop size inside web's
 * column: every labelled node must lie within it. Fails the test otherwise. Dialogs and sheets draw
 * in their own window and are not checked. A capture that web never shows under its header (a card,
 * the reader, sign-in, Android's shell) passes `page = false`.
 */
@OptIn(InternalComposeUiApi::class)
fun checkOnSiteColumn(screen: String, mode: EmberMode = EmberMode.Night, content: @Composable () -> Unit) =
    WindowRecomposerPolicy.withFactory(StillWindowRecomposer) {
        val (window, spans) = labelledSpans(SITE_COLUMN, mode, content)
        val start = (window - SITE_COLUMN) / 2
        val outside = spans.filterValues { (left, right) -> left < start - 1f || right > start + SITE_COLUMN + 1f }
        check(outside.isEmpty()) {
            "$screen: off web's site column, x=$start to ${start + SITE_COLUMN} (use centredMaxWidth, siteColumn or CentredPage, " +
                "base-ui WindowWidthClass.kt): " + outside.entries.joinToString { (k, x) -> "\"${k.take(40)}\" at x=${x.first} to ${x.second}" }
        }
    }

/** Web's site column (SiteFrame.kt: 1200 plus 24 each side), in px; desktop shots are mdpi. */
private const val SITE_COLUMN = 1248

/** The window's width, and each placed node with text or a content description as "label#n" (its n-th in tree order) with its left and right edges in the window. */
private fun labelledSpans(column: Int, mode: EmberMode, content: @Composable () -> Unit): Pair<Int, Map<String, Pair<Float, Float>>> {
    prepareWindow(Shot.DesktopNight.qualifiers)
    return ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
        lateinit var activity: ComponentActivity
        scenario.onActivity {
            activity = it
            it.actionBar?.hide()
            it.setContent {
                // As web with a mouse (SiteFrame.kt, ProvideWebPointerLayout): some pages lay out differently there.
                CompositionLocalProvider(LocalColumnAlignment provides SiteColumnAlignment(column), LocalWebPointerLayout provides true) {
                    Frame(mode, content)
                }
            }
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        val root = generateSequence(listOf<View>(activity.window.decorView)) { views ->
            views.flatMap { v -> if (v is ViewGroup) (0 until v.childCount).map(v::getChildAt) else emptyList() }.ifEmpty { null }
        }.flatten().filterIsInstance<RootForTest>().first()
        val found = linkedMapOf<String, Pair<Float, Float>>()
        val seen = mutableMapOf<String, Int>()
        fun walk(node: SemanticsNode) {
            val label = node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
                ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            val box = node.boundsInWindow
            if (label != null && node.layoutInfo.isPlaced && box.width > 0f) {
                val n = seen.merge(label, 1, Int::plus)
                found["$label#$n"] = box.left to box.right
            }
            node.children.forEach(::walk)
        }
        walk(root.semanticsOwner.unmergedRootSemanticsNode)
        activity.window.decorView.width to found
    }
}

/** Compose's default window recomposer, plus a policy that holds infinite frame loops. */
@OptIn(InternalComposeUiApi::class)
private val StillWindowRecomposer = WindowRecomposerFactory { rootView ->
    rootView.createLifecycleAwareWindowRecomposer(
        object : InfiniteAnimationPolicy {
            override suspend fun <R> onInfiniteOperation(block: suspend () -> R): R = awaitCancellation()
        },
    )
}
