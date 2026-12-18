package com.retro99.home.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.domain.model.BookType
import com.retro99.home.ui.navigation.ContinueReadingLine
import com.retro99.home.ui.navigation.ContinueReadingShelf
import com.retro99.home.ui.navigation.CurrentlyReadingUiModel
import com.retro99.home.ui.navigation.HomeShell
import com.retro99.home.ui.navigation.HomeTab
import com.retro99.home.ui.navigation.MiniPlayer
import com.retro99.home.ui.navigation.rememberHomeNavigationState
import com.retro99.reader.ui.playback.NowPlayingInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatformTools
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What TalkBack reads on the home shell: the tabs, the mini player and the Continue reading card. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class HomeShellSemanticsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    // The mini player's cover (CoilImage) asks Koin for Analytics; started by reflection as in
    // HomeScreenshotTest, so the Koin compiler plugin does not check the module's graph.
    @Before
    fun provideAnalytics() {
        val app = KoinApplication.Companion::class.java.getMethod("init")
            .invoke(KoinApplication.Companion) as KoinApplication
        KoinPlatformTools.defaultContext().startKoin(app)
        app.koin.declare<Analytics>(object : Analytics {
            @Deprecated("Free text is dropped", level = DeprecationLevel.ERROR)
            override fun logException(throwable: Throwable, message: String?) = Unit
            override fun logEvent(event: AnalyticsEvent) = Unit
            override fun setUserId(userId: String?) = Unit
        })
    }

    @After
    fun closeKoin() = stopKoin()

    private val reading = CurrentlyReadingUiModel("local", "p", BookType.EBOOK, "Pride and Prejudice", null, 0.42)

    @Test
    fun tabsAreSelectableTabsInOneGroup() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                HomeShell(HomeTab.Library, {}, showBottomBar = true, showNavigationBar = true, snackbarHost = {}, miniPlayer = {}) {}
            }
        }
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        compose.onNode(hasText("Library") and isTab).assertIsSelected()
        compose.onNode(hasText("Home") and isTab).assertIsNotSelected()
            .onParent().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
    }

    @Test
    fun fourTabsFitAPhoneOf320WithoutClippingALabel() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                Box(Modifier.width(320.dp)) {
                    HomeShell(HomeTab.Saved, {}, showBottomBar = true, showNavigationBar = true, snackbarHost = {}, miniPlayer = {}) {}
                }
            }
        }
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        compose.onNode(hasText("Saved") and isTab).assertIsSelected()
        for (label in listOf("Home", "Library", "Saved", "You")) {
            val layout = mutableListOf<TextLayoutResult>()
            compose.onNode(hasText(label) and isTab, useUnmergedTree = false)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
            val text = layout.single()
            val natural = text.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue("$label needs $natural", natural <= with(compose.density) { (320.dp / 4).toPx() })
        }
    }

    @Test
    fun theCompactContinueCardShowsEyebrowAuthorAndKeepsItsDescription() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                ContinueReadingLine(reading, "Jane Austen", null, {}, {})
            }
        }
        compose.onNodeWithText("CONTINUE READING", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Jane Austen", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Continue reading Pride and Prejudice, 42%").assertHeightIsAtLeast(124.dp)
        compose.onNodeWithContentDescription("Resume reading").assertIsDisplayed()
    }

    @Test
    fun theRailScrollsWhenTheTabsDoNotFit() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Medium) {
                    Box(Modifier.size(600.dp, 240.dp)) {
                        HomeShell(HomeTab.Library, {}, showBottomBar = true, showNavigationBar = true, snackbarHost = {}, miniPlayer = {}) {}
                    }
                }
            }
        }
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        compose.onNode(hasText("You") and isTab).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theNavigationStateHasABackStackForEveryTab() {
        var stacks: Set<HomeTab> = emptySet()
        compose.setContent { stacks = rememberHomeNavigationState().backStacks.keys }
        compose.waitForIdle()
        assertEquals(HomeTab.entries.toSet(), stacks)
    }

    /** QA-BUG-0147: text is never capped (WCAG 1.4.4); a tab shows its label whole or, when four do not fit, only its icon, and is named either way. */
    private fun tabsAt(fontScale: Float, expectLabels: Boolean?) {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale)) {
                    HomeShell(HomeTab.Library, {}, showBottomBar = true, showNavigationBar = true, snackbarHost = {}, miniPlayer = {}) {}
                }
            }
        }
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        val tabs = compose.onAllNodes(isTab).fetchSemanticsNodes()
        assertEquals(4, tabs.size)
        tabs.forEach { tab ->
            val named = !tab.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() ||
                !tab.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty()
            assertTrue("a tab at $fontScale has no name", named)
        }
        val shown = compose.onAllNodes(hasText("Library"), useUnmergedTree = true).fetchSemanticsNodes()
        if (expectLabels != null) assertEquals("labels shown at $fontScale", expectLabels, shown.isNotEmpty())
        shown.forEach { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertFalse("a label is cut off at $fontScale", layouts.single().isLineEllipsized(0))
            assertEquals(1, layouts.single().lineCount)
        }
    }

    @Test fun tabsAtNormalTextShowTheirLabels() = tabsAt(1f, expectLabels = true)
    @Test fun tabsAt130PercentAreWholeOrIconsOnly() = tabsAt(1.3f, expectLabels = null)
    @Test fun tabsAt150PercentAreWholeOrIconsOnly() = tabsAt(1.5f, expectLabels = null)
    @Test fun tabsAt200PercentAreWholeOrIconsOnly() = tabsAt(2f, expectLabels = null)
    @Test fun tabsAtIosLargestTextAreIconsOnlyAndNamed() = tabsAt(3f, expectLabels = false)

    @Test
    fun miniPlayerReadsTheTitleOnceAndNamesItsActions() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                MiniPlayer(NowPlayingInfo("local", "p", BookType.AUDIOBOOK, "Pride and Prejudice", null), true, {}, {}, {})
            }
        }
        val player = compose.onNode(hasText("Pride and Prejudice") and hasClickAction()).fetchSemanticsNode()
        assertEquals(listOf("Listening controls for Pride and Prejudice"), player.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals("Listening controls for Pride and Prejudice", player.config[SemanticsActions.OnClick].label)
    }

    @Test
    fun continueReadingNamesItsLongPressAndFitsTwiceTheFontSize() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    Column { ContinueReadingShelf(reading, "Jane Austen", null, {}, {}) }
                }
            }
        }
        val card = compose.onNode(hasText("Pride and Prejudice") and hasClickAction())
        val node = card.fetchSemanticsNode()
        assertNull(node.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals("Clear", node.config[SemanticsActions.OnLongClick].label)
        // The Resume button stays inside the card instead of being cut off below it.
        val resume = compose.onNode(hasText("Resume")).getBoundsInRoot()
        assertTrue(resume.bottom <= card.getBoundsInRoot().bottom)
    }

    @Test
    fun contentRidesTheKeyboardDirectlyEvenWithTheMiniPlayerBelowIt() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                HomeShell(
                    HomeTab.Library, {}, showBottomBar = true, showNavigationBar = false, snackbarHost = {},
                    miniPlayer = { Box(Modifier.fillMaxWidth().height(64.dp)) },
                ) {
                    Box(Modifier.fillMaxSize().padding(it)) {
                        Box(Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.ime).size(10.dp).testTag("dock"))
                    }
                }
            }
        }
        val keyboard = 300
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            ViewCompat.dispatchApplyWindowInsets(
                view,
                WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard)).setVisible(WindowInsetsCompat.Type.ime(), true).build(),
            )
        }
        compose.waitForIdle()
        val screenBottom = compose.onNodeWithTag("dock").fetchSemanticsNode().let { it.boundsInRoot.bottom }
        val rootHeight = compose.onRoot().fetchSemanticsNode().size.height
        assertEquals((rootHeight - keyboard).toFloat(), screenBottom, 1f)
    }
}
