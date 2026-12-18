package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedFilter
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.SavedSyncState
import com.retro99.saved.domain.model.TextAnchor
import kotlin.test.assertTrue
import kotlin.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** chipsScroll with a width limit (rowMaxWidth): one footer, and the chips still show with a filter active. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w900dp-h400dp-land-mdpi")
class SavedListChipsScrollTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun mark(n: Int) = SavedItem(
        id = "m$n", book = SavedBookRef(key = "library:b", uuid = "b", title = "Book", author = null),
        type = SavedItemType.Highlight,
        location = SavedLocation("c$n.xhtml", null, 0.5, n / 20.0, null, "Chapter $n"),
        anchor = TextAnchor(null, "Quote number $n", null), color = HighlightColor.Default, note = null, audio = null,
        snippetPending = false, createdAt = Instant.fromEpochMilliseconds(0), updatedAt = Instant.fromEpochMilliseconds(0),
        remoteRevision = null,
    )

    @Test fun aWidthLimitedShortListHasOneFooterAndItsChips() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                SavedBookList(
                    items = (1..12).map(::mark), filter = SavedFilter.Highlights, onFilter = {}, isEditing = false,
                    syncState = SavedSyncState.Unknown, onOpen = {}, onDetails = {}, onDelete = {}, onToggleEdit = {},
                    onExport = {}, onSignIn = null, modifier = Modifier, rowMaxWidth = 600.dp, chipsScroll = true,
                )
            }
        }
        rule.waitForIdle()
        assertTrue(rule.onNode(hasText("Highlights")).isDisplayed(), "the active filter chip is not shown")
        // At the end of the list the footer used to render a second time, as the last item.
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToIndex(24)
        rule.waitForIdle()
        rule.onAllNodes(hasText("Export")).assertCountEquals(1)
    }
}
