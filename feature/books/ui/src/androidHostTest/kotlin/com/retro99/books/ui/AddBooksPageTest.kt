package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusText
import com.retro99.books.ui.list.AddBooksMessage
import com.retro99.books.ui.list.AddBooksNote
import com.retro99.books.ui.list.AddBooksPage
import com.retro99.translations.StringRes
import resources.translations.catalogue_removed_note_many
import com.retro99.books.ui.series.LocalWebSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Add books page, full screen (QA-BUG-2267 2385 2404): one main action, two helpers, Your sources, Free books. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2800dp-port-xxhdpi")
class AddBooksPageTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val read = mutableListOf<String>()

    private fun show(
        audioFolder: Boolean = true,
        clipboard: Boolean = true,
        linksWork: Boolean = true,
        offline: Boolean = false,
        web: Boolean = false,
        shortWindow: Boolean = false,
        messages: List<AddBooksMessage> = emptyList(),
    ) {
        compose.setContent {
            val window = LocalWindowInfo.current
            val shortSize = with(LocalDensity.current) { IntSize(800.dp.roundToPx(), 360.dp.roundToPx()) }
            val info = if (shortWindow) object : WindowInfo by window {
                override val containerSize = shortSize
            } else window
            CompositionLocalProvider(LocalWebSite provides web, LocalWindowInfo provides info) {
                ParrotTheme {
                    AddBooksPage(
                        onBack = { calls += "back" },
                        onDevice = { calls += "device" },
                        onAudioFolder = if (audioFolder) ({ calls += "audio" }) else null,
                        onRead = { read += it },
                        onClipboard = if (clipboard) ({ calls += "clipboard" }) else null,
                        linksWork = linksWork,
                        offline = offline,
                        yourSources = { Text("SOURCES SLOT") },
                        onGetBooks = { calls += "getBooks" },
                        onConnectSource = { calls += "connect" },
                        messages = messages,
                    )
                }
            }
        }
    }

    @Test
    fun `Browse catalogues appears once among the ways to add books before Your sources`() {
        show()
        compose.onNodeWithText("Add books").assertIsDisplayed()
        compose.onAllNodesWithText("Browse catalogues").assertCountEquals(1)
        val browse = compose.onNodeWithText("Browse catalogues").assertHasClickAction().getUnclippedBoundsInRoot().top
        val sources = compose.onNode(isHeading() and androidx.compose.ui.test.hasText("Your sources")).getUnclippedBoundsInRoot().top
        assertTrue("catalogue browsing should be above the connected sources", browse < sources)
        compose.onNodeWithText("Get more books").assertDoesNotExist()
        compose.onNodeWithText("Connect a catalogue or server").assertDoesNotExist()
        compose.onNodeWithText("Downloads").assertDoesNotExist()
    }

    @Test
    fun `a note from the host shows in place above the actions and can be dismissed`() {
        var dismissed = 0
        val note = AddBooksNote(StatusText(StringRes.catalogue_removed_note_many, listOf("Home library", 3L)), onDismiss = { dismissed++ })
        show(messages = listOf(AddBooksMessage(StatusKind.Note, note.text, note.onDismiss)))
        compose.onNodeWithText("Removed Home library. Its 3 downloaded books stay in your library.").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `Back is the arrow beside the title`() {
        show()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("back"), calls)
    }

    @Test
    fun `From this device opens the picker`() {
        show()
        compose.onNodeWithText("From this device").assertIsDisplayed().assertHasClickAction().performClick()
        assertEquals(listOf("device"), calls)
        val bounds = compose.onNodeWithText("From this device").getUnclippedBoundsInRoot()
        assertTrue("the device row is 48dp tall or more", bounds.bottom - bounds.top >= 48.dp)
    }

    @Test
    fun `the audiobook folder row opens it and is hidden where the platform keeps none`() {
        show()
        compose.onNodeWithText("Add an audiobook folder").performClick()
        assertEquals(listOf("audio"), calls)
    }

    @Test
    fun `no audiobook folder row on a platform that keeps none`() {
        show(audioFolder = false)
        compose.onAllNodesWithText("Add an audiobook folder").assertCountEquals(0)
    }

    @Test
    fun `Paste a link or text opens a small sheet where Read is the filled action`() {
        show()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithText("Paste a link or text").performClick()
        compose.onNodeWithText("Read").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("The harbour was quiet that morning.")
        compose.onNodeWithText("Read").assertIsEnabled().performClick()
        assertEquals(listOf("The harbour was quiet that morning."), read)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun `landscape paste keeps Read in the scrollable form`() {
        show(shortWindow = true)
        // The catalogue choice precedes the paste row. A landscape reader scrolls it into view before tapping.
        compose.onNodeWithText("Paste a link or text").performScrollTo().assertIsDisplayed().performClick()
        val field = compose.onNode(hasSetTextAction())
        field.assertIsDisplayed().performClick()
        field.performTextInput("Landscape paste")
        field.assertTextContains("Landscape paste").assertIsDisplayed()
        compose.onNodeWithText("Read").assert(hasAnyAncestor(hasScrollAction()))
    }

    @Test
    fun `the paste sheet keeps its text after a Cancel so a refused read can be fixed`() {
        show()
        compose.onNodeWithText("Paste a link or text").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("abc")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Paste a link or text").performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("abc")
    }

    @Test
    fun `Read from clipboard sits in the paste sheet and hides where the platform has none`() {
        show()
        compose.onAllNodesWithText("Read from clipboard").assertCountEquals(0)
        compose.onNodeWithText("Paste a link or text").performClick()
        compose.onNodeWithText("Read from clipboard").performClick()
        assertEquals(listOf("clipboard"), calls)
    }

    @Test
    fun `no clipboard button on the web`() {
        show(clipboard = false)
        compose.onNodeWithText("Paste a link or text").performClick()
        compose.onAllNodesWithText("Read from clipboard").assertCountEquals(0)
    }

    @Test
    fun `native paste without link support points to device files`() {
        show(audioFolder = false, linksWork = false)
        compose.onNodeWithText("Paste a link or text").assertDoesNotExist()
        compose.onNodeWithText("Paste text").performClick()
        compose.onNode(isHeading() and androidx.compose.ui.test.hasText("Paste text")).assertIsDisplayed()
        compose.onNodeWithText("Links cannot be opened here. Paste the page's text, or add the page as an HTML file from this device.")
            .assertIsDisplayed()
        compose.onNodeWithText("from this computer", substring = true).assertDoesNotExist()
    }

    @Test
    fun `web paste without link support still points to computer files`() {
        show(audioFolder = false, clipboard = false, linksWork = false, web = true)
        compose.onNodeWithText("Paste a link or text").assertDoesNotExist()
        compose.onNodeWithText("Paste text").performClick()
        compose.onNode(isHeading() and androidx.compose.ui.test.hasText("Paste text")).assertIsDisplayed()
        compose.onNodeWithText("Links cannot be opened here. Paste the page's text, or add the page as an HTML file from this computer.")
            .assertIsDisplayed()
    }

    @Test
    fun `platforms with link support do not show the fallback note`() {
        show()
        compose.onNodeWithText("Paste a link or text").performClick()
        compose.onNodeWithText("Links cannot be opened here", substring = true).assertDoesNotExist()
    }

    @Test
    fun `catalogue browsing and external servers open their own destinations`() {
        show()
        compose.onNodeWithText("Browse catalogues").performClick()
        compose.onNodeWithText("Connect a server").performClick()
        assertEquals(listOf("getBooks", "connect"), calls)
        val slotBottom = compose.onNodeWithText("SOURCES SLOT").getUnclippedBoundsInRoot().bottom
        val connect = compose.onNodeWithText("Connect a server").getUnclippedBoundsInRoot().top
        assertEquals("gap below Your sources", 12.dp, connect - slotBottom)
    }

    @Test
    fun `offline the hub still opens for Downloads and the bundled classic`() {
        show(offline = true)
        compose.onAllNodesWithText("Needs internet").assertCountEquals(1)
        compose.onNodeWithText("Browse catalogues").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(listOf("getBooks"), calls)
    }

    @Test
    fun `back online the Free books row works again`() {
        show(offline = false)
        compose.onNodeWithText("Browse catalogues").assertIsEnabled().performClick()
        assertEquals(listOf("getBooks"), calls)
    }

    @Test
    fun `offline text-only paste and the catalogue hub need no connection`() {
        show(offline = true, linksWork = false)
        compose.onAllNodesWithText("Needs internet").assertCountEquals(0)
    }

    @Test
    fun `online nothing says Needs internet`() {
        show()
        compose.onAllNodesWithText("Needs internet").assertCountEquals(0)
    }
}
