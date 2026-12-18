package com.retro99.settings.ui.sources

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.StatusButton
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusText
import com.retro99.translations.StringRes
import resources.translations.*
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerType
import com.retro99.settings.ui.servers.model.ServerUiModel
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Redesign A6: Your sources on the Add books page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AddBooksSourcesSemanticsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<String>()
    private var connect = 0

    private val rows = addBooksSourceRows(
        listOf(ServerWithStatusUiModel(ServerUiModel("a", "Calibre at home", ServerType.Audiobookshelf, ""), ServerAuthState.Authenticated("a", "rok", 0L))),
        emptyList(),
    )

    private fun show(rows: List<AddSourceRow>, loading: Boolean = false) = compose.setContent {
        ParrotTheme {
            AddBooksSourcesList(
                rows, loading, onOpen = { opened += it.key }, onConnect = { connect++ },
                dropboxSpec = { StatusLineSpec(StatusKind.Note, Icons.Outlined.Info, StatusText(StringRes.sources_not_set_up), fix = StatusButton(StatusText(StringRes.sources_manage), Unit)) },
            )
        }
    }

    @Test
    fun `each source is one screen reader stop with its title and status`() {
        show(rows)
        compose.onNodeWithContentDescription("Calibre at home, Connected · rok").assertIsDisplayed().performClick()
        assertEquals(listOf("server:a"), opened)
        // The status words are not a second stop beside the row.
        compose.onAllNodesWithText("Connected · rok").assertCountEquals(0)
    }

    @Test
    fun `source cards use the standard twenty dp side margin`() {
        show(rows)

        val card = compose.onNodeWithContentDescription("Calibre at home, Connected · rok")
            .getUnclippedBoundsInRoot()

        assertEquals(20.dp, card.left)
    }

    @Test
    fun `no sources says so in one sentence and adds no second Connect a source button`() {
        show(emptyList())
        compose.onNodeWithText("No servers or accounts connected.", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("Connect a source").assertCountEquals(0)
    }

    @Test
    fun `while the list loads it says Loading and shows no empty sentence`() {
        show(emptyList(), loading = true)
        compose.onNodeWithText("Loading…").assertIsDisplayed()
        compose.onAllNodesWithText("No servers or accounts connected.", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a Dropbox row's Manage button opens that Dropbox like the row does`() {
        show(addBooksSourceRows(listOf(ServerWithStatusUiModel(ServerUiModel("d", "Dropbox", ServerType.Dropbox, ""), ServerAuthState.Authenticated("d", "rok", 0L))), emptyList()))
        compose.onNodeWithText("Manage").assertIsDisplayed().performClick()
        assertEquals(listOf("server:d"), opened)
    }
}
