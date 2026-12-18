package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.books.domain.model.BookType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Round 5, item 6: ReaderScreen builds its page inside ReaderHostFrame (the system Back handler is now registered by the frame, inside
 * BaseScreen's content). The reader the user sees must still close on Back, and the selection and the Listening sheet must still
 * take their Back first, because they register after (inside) the frame. This composes the real frame with the real
 * SelectionBackHandler and the real systemBack rule, in the order ReaderScreen nests them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderHostBackTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun show(selection: Boolean, sheet: Boolean, events: MutableList<String>) {
        var state by mutableStateOf(
            ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", listenPanel = if (sheet) ListenPanelState.Listen else ListenPanelState.Closed),
        )
        var selected by mutableStateOf(selection)
        rule.setContent {
            ReaderHostFrame(
                readerHostBehaviour(hidden = false),
                onSystemBack = {
                    systemBack(
                        state,
                        closeListenSheet = { state = state.copy(listenPanel = ListenPanelState.Closed); events += "sheet" },
                        closeBookPanel = { events += "panel" },
                        closeReader = { events += "close" },
                    )
                },
            ) {
                if (selected) SelectionBackHandler { selected = false; events += "selection" }
            }
        }
        rule.waitForIdle()
    }

    @Test fun `Back in the reader the user sees closes it`() {
        val events = mutableListOf<String>()
        show(selection = false, sheet = false, events = events)
        back()
        assertEquals(listOf("close"), events)
    }

    @Test fun `Back with a selection drops the selection first and the next Back closes the reader`() {
        val events = mutableListOf<String>()
        show(selection = true, sheet = false, events = events)
        back()
        assertEquals(listOf("selection"), events)
        back()
        assertEquals(listOf("selection", "close"), events)
    }

    @Test fun `Back with the Listening sheet open closes the sheet first and the next Back closes the reader`() {
        val events = mutableListOf<String>()
        show(selection = false, sheet = true, events = events)
        back()
        assertEquals(listOf("sheet"), events)
        back()
        assertEquals(listOf("sheet", "close"), events)
    }

    @Test fun `Back with a selection and the sheet open takes the selection then the sheet then closes`() {
        val events = mutableListOf<String>()
        show(selection = true, sheet = true, events = events)
        repeat(3) { back() }
        assertEquals(listOf("selection", "sheet", "close"), events)
    }
}
