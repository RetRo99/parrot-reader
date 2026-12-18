package com.retro99.reader.ui.ask

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h720dp")
class AskEinkScrollingTest {
    @Before
    fun registerActivity() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @Test
    fun growingAnswerJumpsToTheNewBottom() = runComposeUiTest {
        val first = AskMessageUi(id = 1L, fromReader = false, text = "An answer starts.", streaming = true)
        val messages = mutableStateOf(listOf(first))
        setContent {
            ParrotTheme(EmberMode.Eink) {
                AskBookHost(
                    AskUiState(messages = messages.value, configured = true, noticeAccepted = true, phase = AskPhase.Writing),
                    dispatch = {},
                )
            }
        }
        val scroller = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
        assertEquals(0f, scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue())

        val startedAt = mainClock.currentTime
        runOnIdle { messages.value = listOf(first.copy(text = "A new line of the answer.\n".repeat(90))) }
        waitForIdle()

        val axis = scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(axis.maxValue() > 0f, "The longer answer must overflow the sheet")
        assertEquals(axis.maxValue(), axis.value(), "E-ink should follow the longer answer to the bottom")
        val elapsed = mainClock.currentTime - startedAt
        assertTrue(elapsed <= 112, "E-ink should settle in a few frames but took ${elapsed} ms")
    }

    @Test
    fun finishingAnAnswerShowsTheNewSourcesWhenFollowingTheEnd() = checkAnswerCompletion(EmberMode.Eink, following = true)

    @Test
    fun finishingAnAnswerKeepsEarlierTextInView() = checkAnswerCompletion(EmberMode.Eink, following = false)

    @Test
    fun finishingAnAnswerShowsTheNewSourcesInDayMode() = checkAnswerCompletion(EmberMode.Day, following = true)

    private fun checkAnswerCompletion(mode: EmberMode, following: Boolean) = runComposeUiTest {
        val answer = AskMessageUi(id = 1L, fromReader = false, text = "A line of the streaming answer.\n".repeat(60), streaming = true)
        val state = mutableStateOf(AskUiState(messages = listOf(answer), configured = true, noticeAccepted = true, phase = AskPhase.Writing))
        setContent {
            ParrotTheme(mode) {
                Box(Modifier.size(width = 380.dp, height = 550.dp)) {
                    AskContent(state.value, dispatch = {}, title = "Ask this book")
                }
            }
        }
        val scroller = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
        val axis = scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val before = axis.maxValue()
        assertTrue(before > 0f)
        assertEquals(before, axis.value(), "The reader starts at the end of the streamed text")
        if (!following) {
            scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -before) }
            waitForIdle()
            assertEquals(0f, axis.value())
        }

        runOnIdle {
            val source = AskSourceUi(1, "chapter.xhtml", 0.2, "Chapter 1", "The words this answer cites.")
            state.value = state.value.copy(messages = listOf(answer.copy(streaming = false, sources = listOf(source))), phase = AskPhase.Idle)
        }
        waitForIdle()

        assertTrue(axis.maxValue() > before, "The cited passage should add to the scroll range")
        assertEquals(if (following) axis.maxValue() else 0f, axis.value())
    }

    @Test
    fun resizingAfterReadingEarlierInAnAnswerKeepsTheScrollPosition() = runComposeUiTest {
        val answer = AskMessageUi(id = 1L, fromReader = false, text = "An earlier line of the answer.\n".repeat(90))
        val state = AskUiState(messages = listOf(answer), configured = true, noticeAccepted = true)
        val height = mutableStateOf(550.dp)
        setContent {
            ParrotTheme(EmberMode.Eink) {
                Box(Modifier.size(width = 380.dp, height = height.value)) {
                    AskContent(state, dispatch = {}, title = "Ask this book")
                }
            }
        }
        val scroller = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
        val axis = scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val initialMax = axis.maxValue()
        assertTrue(initialMax > 0f)
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -initialMax) }
        waitForIdle()
        assertEquals(0f, axis.value())

        runOnIdle { height.value = 300.dp }
        waitForIdle()
        assertTrue(axis.maxValue() > initialMax, "A shorter viewport must increase the scroll range")
        assertEquals(0f, axis.value(), "Resizing alone should not move the reader")
    }

}
