package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.testing.isHiddenFromSessionReplay
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import kotlin.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/** The owner's rule for session replay: whatever shows a reader's highlights, notes or quotes is blank in a recording. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedSessionReplayMaskTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aNoteBoxIsHiddenFromSessionReplay() {
        rule.setContent { ParrotTheme(EmberMode.Day) { SavedNoteBox("my private thought", Modifier.testTag("note")) } }
        assertTrue(rule.onNodeWithTag("note").fetchSemanticsNode().isHiddenFromSessionReplay())
    }

    @Test
    fun aSavedItemRowIsHiddenFromSessionReplay() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                SavedItemRow(item = bookmark, isEditing = false, onClick = {}, onLongClick = {}, onDelete = {}, modifier = Modifier.testTag("row"))
            }
        }
        assertTrue(rule.onNodeWithTag("row").fetchSemanticsNode().isHiddenFromSessionReplay())
    }

    private val bookmark = SavedItem(
        id = "b1",
        book = SavedBookRef(key = "library:1", uuid = "u1", title = "Book", author = null),
        type = SavedItemType.Bookmark,
        location = SavedLocation(href = "c1.xhtml", mediaType = null, progression = 0.5, totalProgression = 0.25, position = null, chapterTitle = "Chapter One"),
        anchor = null,
        color = null,
        note = null,
        audio = null,
        snippetPending = false,
        createdAt = Instant.fromEpochMilliseconds(0),
        updatedAt = Instant.fromEpochMilliseconds(0),
        remoteRevision = null,
    )
}
