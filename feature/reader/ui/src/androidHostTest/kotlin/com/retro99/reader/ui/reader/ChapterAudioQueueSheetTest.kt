package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.ParrotTheme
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class ChapterAudioQueueSheetTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val entries = mutableStateOf(emptyList<ChapterAudioQueueEntry>())

    private fun showQueue(onClear: () -> Unit = {}) {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ChapterAudioQueueSheet(
                    ui = chapterAudioQueueUi(entries.value, running = null),
                    isEink = false,
                    actions = ChapterAudioQueueActions(onDismiss = {}, onClear = onClear),
                )
            }
        }
    }

    @Test fun theHeaderStaysInPlaceWhenTheLastChapterLeaves() {
        entries.value = listOf(entry("II"))
        showQueue()
        val title = rule.onNodeWithText("Chapter audio")
        val busyTop = title.getBoundsInRoot().top
        rule.runOnIdle { entries.value = emptyList() }
        assertEquals(busyTop, title.getBoundsInRoot().top)
    }

    @Test fun aNumeralOnlyTitleHasAChapterLabel() {
        entries.value = listOf(entry("II"))
        showQueue()
        rule.onNodeWithText("Chapter 2").assertIsDisplayed()
    }

    @Test fun clearQueueSignalsConfirmationAndClearsOnlyAfterConfirming() {
        entries.value = listOf(entry("II"), entry("III").copy(jobId = "chapter-three"))
        var clearCalls = 0
        showQueue(onClear = { clearCalls++ })

        rule.onNodeWithText("Clear queue…").performClick()
        rule.onNodeWithText("Clear the queue?").assertIsDisplayed()
        rule.onNodeWithText("Chapters already prepared stay. The one preparing now stops.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(0, clearCalls)

        rule.onNodeWithText("Clear queue…").performClick()
        rule.onNodeWithText("Clear queue").performClick()
        assertEquals(1, clearCalls)
    }

    @Test fun aNarrowWebReaderSheetOpensAtTheBottomEvenWithAMouse() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(
                    LocalReaderSheetsArePanels provides true,
                    LocalWebPointerLayout provides true,
                ) {
                    ReaderSheet(docked = false, onDismiss = {}, footer = null) {
                        Text("Reader sheet", Modifier.fillMaxWidth())
                    }
                }
            }
        }
        val bounds = rule.onNodeWithText("Reader sheet").getBoundsInRoot()
        assertTrue("the sheet should span the narrow window: $bounds", bounds.right - bounds.left >= 390.dp)
        assertTrue("the sheet should open at the bottom: $bounds", bounds.top > 500.dp)
    }

    private fun entry(title: String) = ChapterAudioQueueEntry(
        jobId = "chapter",
        chapterHref = "chapter.xhtml",
        chapterTitle = title,
        bookTitle = "Test book",
        startSentenceIndex = 0,
        isRunning = false,
    )
}
