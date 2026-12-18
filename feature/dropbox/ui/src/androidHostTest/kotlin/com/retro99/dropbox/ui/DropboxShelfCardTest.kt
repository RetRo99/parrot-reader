package com.retro99.dropbox.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.server.dropbox.DropboxPhase
import com.retro99.server.dropbox.DropboxStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.ExternalResource
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DropboxShelfCardTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a Dropbox with no folder yet offers a Dropbox folder`() {
        var chosen = 0
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                DropboxShelfCard(DropboxStatus("", null, 0, 0L, DropboxPhase.Idle), {}, { chosen++ })
            }
        }
        compose.onNodeWithText("Dropbox connected").assertExists()
        compose.onNodeWithText("Choose a Dropbox folder").performClick()
        assertEquals(1, chosen)
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp-mdpi")
    fun `empty Dropbox notice and action fit a narrow Library`() = assertEmptyFolderStrip(1f)

    @Test
    @Config(qualifiers = "en-w320dp-h640dp-mdpi")
    fun `empty Dropbox notice and action fit a narrow Library with large text`() = assertEmptyFolderStrip(2f)

    private fun assertEmptyFolderStrip(fontScale: Float) {
        val notice = "No books in this Dropbox folder."
        val action = "Choose another Dropbox folder"
        val serverId = "empty-dropbox"
        val server = DropboxShelfServer(serverId, DropboxStatus("Books", "/Books", 0, 1L, DropboxPhase.Idle))
        val state = DropboxShelfState(available = true, servers = listOf(server))
        var chosenServer: String? = null

        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ParrotTheme(EmberMode.Night) {
                    DropboxShelfStrip(state, onReconnect = {}, onChooseFolder = { chosenServer = it })
                }
            }
        }

        listOf(notice, action).forEach { label ->
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            val lines = 0 until layout.lineCount
            assertFalse("$label is ellipsized at scale $fontScale", lines.any(layout::isLineEllipsized))
            assertFalse("$label is clipped vertically at scale $fontScale", layout.didOverflowHeight)
            assertEquals(label.length, layout.getLineEnd(lines.last))
            // Compose's wrap-content layout can round its text box down by a fraction of a pixel.
            assertTrue("$label is clipped horizontally at scale $fontScale", lines.all {
                layout.getLineLeft(it) >= -1f && layout.getLineRight(it) <= layout.size.width + 1f
            })
        }
        compose.onNode(hasText(action) and hasClickAction())
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(serverId, chosenServer)
    }
}
