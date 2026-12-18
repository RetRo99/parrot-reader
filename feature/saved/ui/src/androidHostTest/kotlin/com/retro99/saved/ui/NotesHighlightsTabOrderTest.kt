package com.retro99.saved.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import com.retro99.saved.domain.model.SavedSyncState
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import androidx.compose.ui.unit.dp
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.TextAnchor
import com.retro99.saved.ui.library.NotesHighlightsContent
import com.retro99.saved.ui.library.NotesHighlightsIntent
import com.retro99.saved.ui.library.NotesHighlightsViewState
import com.retro99.saved.domain.readwise.ReadwiseLocal
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.time.Instant

/** QA-BUG-1066: Tab on Notes & highlights reaches Back before the search field and the list. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class NotesHighlightsTabOrderTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideReadwise() {
        val service = fakeReadwiseService(ReadwiseLocal())
        startKoin { modules(module { single { service } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun `empty signed out Saved offers the same single sign in action as Home`() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ProvideWindowWidthClass {
                    NotesHighlightsContent(
                        NotesHighlightsViewState(isLoading = false, syncState = SavedSyncState.SignedOut),
                        IntentDispatcher {},
                        bookKey = null,
                        showBack = false,
                        onSignIn = {}, onOpenSources = {},
                    )
                }
            }
        }
        rule.onAllNodesWithText("Sign in").assertCountEquals(1)
        rule.onAllNodesWithText("Sync & sources").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-port-xxhdpi")
    fun `the Saved heading uses the German tab label`() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ProvideWindowWidthClass {
                    NotesHighlightsContent(
                        NotesHighlightsViewState(),
                        IntentDispatcher {},
                        bookKey = null,
                        showBack = false,
                        onSignIn = {},
                        onOpenSources = {},
                    )
                }
            }
        }
        rule.onNodeWithText("Gespeichert", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Saved", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `the first Tab stop is Back`() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ProvideWindowWidthClass {
                    NotesHighlightsContent(NotesHighlightsViewState(), IntentDispatcher {}, bookKey = null, showBack = true, onSignIn = {}, onOpenSources = {})
                }
            }
        }
        rule.onRoot().performKeyInput { pressKey(Key.Tab) }
        rule.waitForIdle()
        val config = rule.onNode(isFocused()).fetchSemanticsNode().config
        val name = (config.getOrNull(SemanticsProperties.ContentDescription) ?: config.getOrNull(SemanticsProperties.Text)?.map { it.text })
            ?.joinToString() ?: "?"
        assertEquals("Back", name)
    }

    @Test
    fun `Saved uses a short visual search hint and a descriptive accessibility label`() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Box(Modifier.width(320.dp)) {
                    NotesHighlightsContent(NotesHighlightsViewState(), IntentDispatcher {}, bookKey = null,
                        showBack = false, onSignIn = {}, onOpenSources = {})
                }
            }
        }
        rule.onNodeWithText("Search", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Search highlights, notes, bookmarks and words").assertExists()
    }

    @Test
    fun `missing copy notice identifies the copy in a snackbar without moving the list`() {
        var recoveryCount = 0
        val missing = highlight("missing", "Missing Book", "Missing book quote")
        val other = highlight("local", "Local Book", "Local book quote")
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Box(Modifier.width(320.dp)) {
                    var state by remember { mutableStateOf(NotesHighlightsViewState(items = listOf(missing, other))) }
                    NotesHighlightsContent(
                        state,
                        IntentDispatcher { intent ->
                            when (intent) {
                                is NotesHighlightsIntent.OpenItem -> state = state.copy(unavailableItemId = intent.item.id)
                                NotesHighlightsIntent.DismissUnavailable -> state = state.copy(unavailableItemId = null)
                                else -> Unit
                            }
                        },
                        bookKey = null,
                        showBack = false,
                        onSignIn = {},
                        onOpenSources = { recoveryCount++ },
                    )
                }
            }
        }
        fun top(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot().top
        val firstTop = top("Missing book quote")
        val secondTop = top("Local book quote")
        assertTrue("the list shows its items in order", firstTop < secondTop)
        rule.onNodeWithText("Missing book quote", useUnmergedTree = true).performTouchInput { click() }
        val notice = rule.onNodeWithText("This copy of “Missing Book” isn’t available on this device", useUnmergedTree = true)
        notice.assertExists()
        rule.onNodeWithText("Local Book").assertExists()
        assertEquals("the first item stays where it was", firstTop, top("Missing book quote"))
        assertEquals("the second item stays where it was", secondTop, top("Local book quote"))
        rule.onNodeWithText("Sign in").assertDoesNotExist()
        rule.onNodeWithText("Sync & sources").performClick()
        rule.runOnIdle { assertEquals(1, recoveryCount) }
        notice.assertDoesNotExist()
    }

    private fun highlight(id: String, title: String, quote: String) = SavedItem(
        id = id,
        book = SavedBookRef(key = "library:$id", uuid = id, title = title, author = null),
        type = SavedItemType.Highlight,
        location = SavedLocation(href = "chapter.xhtml", mediaType = null, progression = 0.5,
            totalProgression = 0.25, position = null, chapterTitle = "Chapter One"),
        anchor = TextAnchor(before = null, quote = quote, after = null),
        color = HighlightColor.Default,
        note = null,
        audio = null,
        snippetPending = false,
        createdAt = Instant.fromEpochMilliseconds(0),
        updatedAt = Instant.fromEpochMilliseconds(0),
        remoteRevision = null,
    )
}
