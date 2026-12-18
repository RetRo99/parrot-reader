package com.retro99.home.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.unit.dp
import com.retro99.home.ui.navigation.ContinueReadingShelf
import com.retro99.home.ui.navigation.CurrentlyReadingUiModel
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import androidx.compose.runtime.CompositionLocalProvider
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookType
import com.retro99.home.ui.home.HomeBook
import com.retro99.home.ui.home.HomeContent
import com.retro99.home.ui.home.HomeGoalLine
import com.retro99.home.ui.home.HomeScreenContent
import com.retro99.home.ui.home.HomeUpNextItem
import com.retro99.home.ui.home.UpNextCaption
import com.retro99.onboarding.domain.LibraryCard
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoiceStatus
import com.retro99.onboarding.ui.LibraryVoiceCardContent
import org.junit.After
import org.junit.Assert.assertEquals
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

/** Home’s Continue action, listening shortcut and goal summary. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class HomeContinueCardTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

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

    private fun book(type: BookType) =
        HomeBook("s", "b", type, "Emma", null, "Jane Austen", 0.3, null, BookReadingState.Started, 9)

    private fun show(
        type: BookType,
        goal: HomeGoalLine? = null,
        listenBusy: Boolean = false,
        onListen: (HomeBook) -> Unit = {},
        width: WindowWidthClass = WindowWidthClass.Compact,
        onOpenStatistics: () -> Unit = {},
        onContinue: (HomeBook) -> Unit = {},
    ) = compose.setContent {
        ParrotTheme(EmberMode.Day) {
            CompositionLocalProvider(LocalWindowWidthClass provides width) {
                HomeScreenContent(true, HomeContent(book(type), emptyList()), goal, null, onContinue, {}, { _, _ -> }, {}, onListen = onListen, listenBusy = listenBusy, onOpenStatistics = onOpenStatistics)
            }
        }
    }

    @Test
    fun anEbookCardShowsOneFilledContinueAction() {
        show(BookType.EBOOK)
        compose.onAllNodesWithText("Listen").assertCountEquals(0)
        compose.onAllNodes(hasClickAction() and hasText("Continue reading")).assertCountEquals(1)
    }

    @Test
    fun theSetupVoiceReplacesOrdinaryPlayWhileContinueStillOpensTheBook() {
        var opened: HomeBook? = null
        val voice = VoiceId("supertonic:9")
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                HomeScreenContent(
                    true, HomeContent(book(BookType.EBOOK), emptyList()), null, null,
                    { opened = it }, {}, { _, _ -> }, {},
                    voiceControls = {
                        LibraryVoiceCardContent(
                            LibraryCard.Preparing(voice, VoiceStatus.Downloading(voice, 41, 145)),
                            onPlay = { error("Play is disabled until Elliot is ready") },
                        )
                    },
                )
            }
        }
        compose.onNodeWithContentDescription("Listen to Emma").assertDoesNotExist()
        compose.onNodeWithText("Play with Elliot").assertIsNotEnabled()
        val continueActions = compose.onAllNodes(hasClickAction() and hasText("Continue reading"))
        continueActions.assertCountEquals(1)
        continueActions[0].performClick()
        assertEquals("b", opened?.uuid)
    }

    @Test
    fun anAudiobookCardHasTheSameOneAction() {
        show(BookType.AUDIOBOOK)
        compose.onAllNodesWithText("Listen").assertCountEquals(0)
        compose.onAllNodes(hasClickAction() and hasText("Continue reading")).assertCountEquals(1)
    }

    @Test
    fun theOneActionOpensTheBook() {
        var opened: HomeBook? = null
        show(BookType.EBOOK) { opened = it }
        compose.onAllNodes(hasClickAction() and hasText("Continue reading"))[0].performClick()
        assertEquals("b", opened?.uuid)
    }

    @Test
    fun audiobookHasOneAccessibleContinueStopWithBookAndProgress() {
        show(BookType.AUDIOBOOK)
        val hidden = SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)
        for (unmerged in listOf(false, true)) {
            compose.onAllNodes(hasClickAction() and !hidden, useUnmergedTree = unmerged).assertCountEquals(1)
            compose.onNodeWithContentDescription("Continue reading Emma by Jane Austen, 30%", useUnmergedTree = unmerged)
                .assertHasClickAction()
        }
    }

    @Test
    fun theEbookCardOnAPhoneHasARoundPlayThatListens() {
        var listened: HomeBook? = null
        show(BookType.EBOOK, onListen = { listened = it })
        val hidden = SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)
        compose.onAllNodes(hasClickAction() and !hidden).assertCountEquals(2)
        compose.onNodeWithContentDescription("Listen to Emma").assertHasClickAction().performClick()
        assertEquals("b", listened?.uuid)
    }

    @Test
    fun theEbookListenActionIsStillSeparatelyAccessibleOnAWideWindow() {
        var listened: HomeBook? = null
        show(BookType.EBOOK, onListen = { listened = it }, width = WindowWidthClass.Expanded)
        val hidden = SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)
        compose.onAllNodes(hasClickAction() and !hidden).assertCountEquals(2)
        compose.onNodeWithContentDescription("Listen to Emma").performClick()
        assertEquals("b", listened?.uuid)
    }

    @Test
    fun theListenActionShowsARingOnlyWhileItStarts() {
        val ring = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        show(BookType.EBOOK, listenBusy = false)
        compose.onAllNodes(ring, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun theListenActionShowsARingWhileItStarts() {
        val ring = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        show(BookType.EBOOK, listenBusy = true)
        compose.onAllNodes(ring, useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithContentDescription("Listen to Emma").assertHasClickAction()
    }

    @Test
    fun goalCardHasOneAccessibleLabelWithDailyStreakAndYearlyProgress() {
        show(BookType.AUDIOBOOK, goal = HomeGoalLine(20, 49, 1f, 6, 12, 7, 2026))
        val goal = "Reading goal. Today · 49 of 20 min. Streak: 6 days. Books in 2026: 7 of 12"
        for (unmerged in listOf(false, true)) {
            compose.onNodeWithContentDescription(goal, useUnmergedTree = unmerged).assertHasClickAction()
        }
        compose.onAllNodesWithText("Streak: 6 days").assertCountEquals(0)
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    // QA-BUG-2515: the goal card had no tap action.
    @Test
    fun tappingTheGoalCardOpensStatisticsAsOneButtonOfAtLeast48dp() {
        var opened = 0
        show(BookType.AUDIOBOOK, goal = HomeGoalLine(20, 9, 0.45f, 6, 12, 7, 2026), onOpenStatistics = { opened++ })
        val card = compose.onNodeWithContentDescription("Reading goal. Today · 9 of 20 min. Streak: 6 days. Books in 2026: 7 of 12")
        card.assertHasClickAction()
        card.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        card.assertHeightIsAtLeast(48.dp)
        card.performClick()
        assertEquals(1, opened)
    }

    @Test
    fun booksOnlyGoalLabelOmitsUnconfiguredDailyGoalAndStreak() {
        show(BookType.AUDIOBOOK, goal = HomeGoalLine(0, 0, 0f, 0, 12, 7, 2026))
        compose.onNodeWithContentDescription("Reading goal. Books in 2026: 7 of 12").assertHasClickAction()
    }

    @Test
    fun emptyHomeDescribesReadingActivity() {
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                HomeScreenContent(true, HomeContent(null, emptyList()), null, null, {}, {}, { _, _ -> }, {})
            }
        }
        compose.onAllNodesWithText("No books yet").assertCountEquals(0)
        compose.onAllNodesWithText("No reading yet").assertCountEquals(1)
    }

    @Test
    fun aFailedLoadSaysSoAndNeverShowsTheEmptyState() {
        var retried = 0
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                HomeScreenContent(false, HomeContent(null, emptyList()), null, null, {}, {}, { _, _ -> }, {}, loadFailed = true, onRetry = { retried++ })
            }
        }
        compose.onAllNodesWithText("Couldn’t load your books").assertCountEquals(1)
        compose.onAllNodesWithText("No reading yet").assertCountEquals(0)
        compose.onNodeWithText("Try again").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun theEmptyStateWaitsForTheSeriesPart() {
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                HomeScreenContent(true, HomeContent(null, emptyList()), null, null, {}, {}, { _, _ -> }, {}, upNextLoaded = false)
            }
        }
        compose.onAllNodesWithText("No reading yet").assertCountEquals(0)
    }

    @Test
    fun twoUpNextBooksWithTheSameUuidOnTwoServersBothShowAndOpenTheirOwn() {
        val opened = mutableListOf<Pair<String, String>>()
        val items = listOf(
            HomeUpNextItem("s1", "same", "First", null, UpNextCaption.Percent(10)),
            HomeUpNextItem("s2", "same", "Second", null, UpNextCaption.Percent(20)),
        )
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                HomeScreenContent(true, HomeContent(null, items), null, null, {}, {}, { server, uuid -> opened += server to uuid }, {})
            }
        }
        compose.onNodeWithContentDescription("Second, 20%", substring = true).performClick()
        assertEquals(listOf("s2" to "same"), opened)
    }

    /** dfix-audit-held-2 (audit M31): the round Play is a 48dp button; the shelf card's filled Resume too. */
    @Test
    fun theRoundPlayIsA48dpButton() {
        show(BookType.EBOOK)
        val play = compose.onNodeWithContentDescription("Listen to Emma")
        play.assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        assertEquals(androidx.compose.ui.semantics.Role.Button, play.fetchSemanticsNode().config[SemanticsProperties.Role])
    }

    @Test
    fun theShelfCardsResumeButtonIs48dpTall() {
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                ContinueReadingShelf(CurrentlyReadingUiModel("local", "p", BookType.EBOOK, "Pride and Prejudice", null, 0.42), "Jane Austen", null, {}, {})
            }
        }
        compose.onNodeWithText("Resume").assertHeightIsAtLeast(48.dp).assertHasClickAction()
    }
}
