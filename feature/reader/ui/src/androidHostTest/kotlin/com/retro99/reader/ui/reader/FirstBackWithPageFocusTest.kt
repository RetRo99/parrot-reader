package com.retro99.reader.ui.reader

import android.content.ComponentName
import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.reader.comic.ComicUiState
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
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

/** An Activity wired as MainActivity wires its key dispatch. */
class BackKeyActivity : ComponentActivity() {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        dispatchKeyEventKeepingBack(event, primaryActionMode, backPress) { viaViewsLog += "${it.action}/${it.repeatCount}"; super.dispatchKeyEvent(it) }

    /** Every event that went through the view tree, as "action/repeatCount". */
    val viaViewsLog = mutableListOf<String>()

    private val backPress = BackPress()
    private var primaryActionMode: ActionMode? = null

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) backPress.reset()
    }

    override fun onPause() {
        super.onPause()
        backPress.reset()
    }

    override fun onActionModeStarted(mode: ActionMode) {
        super.onActionModeStarted(mode)
        if (mode.type == ActionMode.TYPE_PRIMARY) primaryActionMode = mode
    }

    override fun onActionModeFinished(mode: ActionMode) {
        super.onActionModeFinished(mode)
        if (mode === primaryActionMode) primaryActionMode = null
    }
}

/**
 * QA-BUG-0807: a tap on the book page leaves view focus on its WebView (a View inside the Compose tree). Compose's root then
 * took the first Back for itself (to pull focus into Compose), so the Activity never saw it: the first system Back after
 * Play did nothing and the second one left the reader.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirstBackWithPageFocusTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, BackKeyActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<BackKeyActivity>()

    @Test fun firstBackLeavesTheReaderWhilePageViewHasFocus() {
        val events = mutableListOf<String>()
        lateinit var page: View
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "close" },
            )
            // The reader's own Box is a focus target (ReaderScreen), with the page's view inside it.
            Box(Modifier.fillMaxSize().focusable()) {
                AndroidView(factory = { ctx ->
                    View(ctx).apply { isFocusable = true; isFocusableInTouchMode = true }.also { page = it }
                })
            }
        }
        rule.runOnUiThread { page.requestFocus() }
        rule.waitForIdle()
        assertTrue("the page view must hold focus for this to be the bug", page.hasFocus())

        pressBack()

        assertEquals(listOf("close"), events)
    }

    @Test fun backStillClosesTheSelectionFirstThenTheReader() {
        val events = mutableListOf<String>()
        var selected by mutableStateOf(true)
        lateinit var page: View
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "close" },
            )
            if (selected) SelectionBackHandler { events += "dismiss"; selected = false }
            Box(Modifier.fillMaxSize().focusable()) {
                AndroidView(factory = { ctx ->
                    View(ctx).apply { isFocusable = true; isFocusableInTouchMode = true }.also { page = it }
                })
            }
        }
        rule.runOnUiThread { page.requestFocus() }
        rule.waitForIdle()

        pressBack()
        assertEquals(listOf("dismiss"), events)
        pressBack()
        assertEquals(listOf("dismiss", "close"), events)
    }

    @Test fun otherKeysStillGoThroughTheViews() {
        val seen = mutableListOf<Int>()
        lateinit var page: View
        rule.setContent {
            AndroidView(factory = { ctx ->
                View(ctx).apply {
                    isFocusable = true
                    isFocusableInTouchMode = true
                    setOnKeyListener { _, code, _ -> seen += code; true }
                }.also { page = it }
            })
        }
        rule.runOnUiThread { page.requestFocus() }
        rule.waitForIdle()

        rule.runOnUiThread { rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN)) }

        assertEquals(listOf(KeyEvent.KEYCODE_VOLUME_DOWN), seen)
    }

    /**
     * A focused Compose text field (hardware keyboard, no soft keyboard) still gets the Back key through the view tree first, so it
     * can drop its focus before the screen closes. Whether Compose itself drops the focus is its own; what must not change is that
     * the key reaches it.
     */
    @Test fun backStillReachesAFocusedComposeTextField() {
        val events = mutableListOf<String>()
        var fieldSawBack = false
        val requester = FocusRequester()
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "close" },
            )
            BasicTextField(
                value = "x",
                onValueChange = {},
                modifier = Modifier.focusRequester(requester).onPreviewKeyEvent {
                    if (it.key == Key.Back) fieldSawBack = true
                    fieldSawBack
                },
            )
        }
        rule.runOnUiThread {
            // As on a device, once a field is focused the Compose view holds the window's view focus.
            rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0).requestFocus()
            requester.requestFocus()
        }
        rule.waitForIdle()

        pressBack()

        assertTrue("the field must see Back", fieldSawBack)
        assertEquals(emptyList<String>(), events)
    }

    /** ComicReader has its own Back key handler (Compose focus on its pages): one Back closes the comic. */
    @Test fun backStillClosesTheComicReader() {
        val intents = mutableListOf<ReaderIntent>()
        rule.setContent {
            ParrotTheme { ComicReader(
                ReaderViewState(
                    bookType = BookType.EBOOK, bookUuid = "comic", bookKind = BookKind.COMIC, bookTitle = "t", bookAuthor = "a",
                    comic = ComicUiState(pages = (1..4).map { "pages/$it.jpg" }, page = 1, rightToLeft = false),
                ),
                IntentDispatcher<ReaderIntent> { intents += it },
            ) }
        }
        rule.waitForIdle()

        pressBack()

        assertTrue("Back must send Close, saw $intents", ReaderIntent.Close in intents)
    }

    /** A primary action mode (a text field's selection bar) is finished by the first Back, even while the page view has focus. */
    @Test fun firstBackFinishesAPrimaryActionMode() {
        val events = mutableListOf<String>()
        var finished = false
        lateinit var page: View
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "close" },
            )
            Box(Modifier.fillMaxSize().focusable()) {
                AndroidView(factory = { ctx ->
                    View(ctx).apply { isFocusable = true; isFocusableInTouchMode = true }.also { page = it }
                })
            }
        }
        rule.runOnUiThread {
            page.requestFocus()
            page.startActionMode(object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu) = true
                override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
                override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
                override fun onDestroyActionMode(mode: ActionMode) { finished = true }
            }, ActionMode.TYPE_PRIMARY)
        }
        rule.waitForIdle()

        pressBack()

        assertTrue("the first Back finishes the action mode", finished)
        assertEquals(emptyList<String>(), events)
    }

    @Test fun onlyAPlainViewWithNoActionModeBypassesTheViews() {
        val ctx = rule.activity
        assertTrue(backBypassesViews(View(ctx), null))
        assertTrue("nothing focused", !backBypassesViews(null, null))
        assertTrue("a text editor keeps the view tree's Back", !backBypassesViews(android.widget.EditText(ctx), null))
    }

    private fun pressBack() {
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        rule.waitForIdle()
    }
}
