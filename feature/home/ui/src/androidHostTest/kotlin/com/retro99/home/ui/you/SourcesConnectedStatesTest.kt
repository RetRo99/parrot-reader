package com.retro99.home.ui.you

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerType
import com.retro99.settings.ui.hardcover.HardcoverRowStatus
import com.retro99.settings.ui.hardcover.HardcoverSettingsRow
import com.retro99.settings.ui.servers.ServerManagementScreenContent
import com.retro99.settings.ui.servers.ServerManagementViewState
import com.retro99.settings.ui.servers.model.ServerUiModel
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import com.retro99.settings.ui.sources.SourceState
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The Sync & sources list with connected accounts: who is connected stays on each row, and a row reads as one item. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h2400dp")
class SourcesConnectedStatesTest {
    @Before
    fun registerActivity() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    private val audiobooks = ServerWithStatusUiModel(
        ServerUiModel("abs", "Home audiobooks", ServerType.Audiobookshelf, "https://abs.example.org"),
        ServerAuthState.Authenticated("abs", "rok", 0),
    )

    private fun androidx.compose.ui.test.ComposeUiTest.showPage(
        rows: Map<String, IntegrationSourceUi>,
        opened: MutableList<String> = mutableListOf(),
        servers: List<ServerWithStatusUiModel> = emptyList(),
        isLoading: Boolean = false,
        serverListLoadFailed: Boolean = false,
    ) = setContent {
        ParrotTheme(EmberMode.Night) {
            ServerManagementScreenContent(
                viewState = ServerManagementViewState(isLoading = isLoading, servers = servers, serverListLoadFailed = serverListLoadFailed),
                intentDispatcher = IntentDispatcher {}, failedLoginServerIds = emptySet(), onBack = {},
                onOpenSyncAndBackup = {}, onSignOutOfParrotCloud = {},
                sourceRow = { key ->
                    if (key == "hardcover") {
                        HardcoverSettingsRow(HardcoverRowStatus.NotConnected, onClick = { opened += "hardcover" })
                    } else {
                        IntegrationSourceRowContent(
                            key, rows.getValue(key),
                            onCloud = { opened += "cloud" }, onDropbox = { opened += "dropbox" },
                            onKosync = { opened += "koreader" }, onReadwise = { opened += "readwise" },
                        )
                    }
                },
            )
        }
    }

    private val signedOutRows = mapOf(
        "cloud" to IntegrationSourceUi(SourceState.SignedOut), "dropbox" to IntegrationSourceUi(SourceState.NotSetUp),
        "koreader" to IntegrationSourceUi(SourceState.NotSetUp), "readwise" to IntegrationSourceUi(SourceState.NotSetUp),
    )

    @Test
    fun cloudSignedInShowsTheAccountEmail() = runComposeUiTest {
        showPage(signedOutRows + ("cloud" to IntegrationSourceUi(SourceState.Connected, "reader@example.org")))
        onNodeWithContentDescription("Parrot Cloud, Connected · reader@example.org").assertExists()
    }

    @Test
    fun cloudSyncFailedOpensItsOwnPageWhereTheFixLives() = runComposeUiTest {
        val opened = mutableListOf<String>()
        showPage(signedOutRows + ("cloud" to IntegrationSourceUi(SourceState.Failed, null)), opened)
        onNodeWithContentDescription("Parrot Cloud, Connection failed").assertExists()
        onNodeWithContentDescription("Parrot Cloud, Connection failed").performClick()
        assertEquals(listOf("cloud"), opened)
    }

    @Test
    fun koreaderConnectedShowsItsUsername() = runComposeUiTest {
        showPage(signedOutRows + ("koreader" to IntegrationSourceUi(SourceState.Connected, "rok-kobo")))
        onNodeWithContentDescription("KOReader sync, Connected · rok-kobo").assertExists()
    }

    @Test
    fun readwiseConnectedAndExpired() {
        runComposeUiTest {
            showPage(signedOutRows + ("readwise" to IntegrationSourceUi(SourceState.Connected)))
            onNodeWithContentDescription("Readwise, Connected").assertExists()
        }
        runComposeUiTest {
            showPage(signedOutRows + ("readwise" to IntegrationSourceUi(SourceState.SignedOut)))
            onNodeWithContentDescription("Readwise, Signed out").assertExists()
        }
    }

    @Test
    fun audiobookServerRowShowsItsAccount() = runComposeUiTest {
        showPage(signedOutRows, servers = listOf(audiobooks))
        onNodeWithContentDescription("Home audiobooks, Connected · rok").assertExists()
    }

    @Test
    fun aRowTitleAndStatusAreOneClickableNode() = runComposeUiTest {
        val opened = mutableListOf<String>()
        showPage(signedOutRows, opened)
        onNodeWithContentDescription("Parrot Cloud, Signed out").assertHasClickAction().performClick()
        assertEquals(listOf("cloud"), opened)
    }

    @Test
    fun dropboxRowIsNotShownWhileTheServerListLoads() = runComposeUiTest {
        showPage(signedOutRows, isLoading = true)
        onNodeWithContentDescription("Dropbox, Not set up").assertDoesNotExist()
    }

    @Test
    fun dropboxRowIsNotShownWhenTheServerListFailedToLoad() = runComposeUiTest {
        showPage(signedOutRows, serverListLoadFailed = true)
        onNodeWithContentDescription("Dropbox, Not set up").assertDoesNotExist()
    }

    @Test
    fun dropboxRowIsShownOnceTheListLoadedWithoutADropboxServer() = runComposeUiTest {
        showPage(signedOutRows)
        onNodeWithContentDescription("Dropbox, Not set up").assertExists()
    }

    @Test
    fun aRowStatusIsNotASeparateNodeForAScreenReader() = runComposeUiTest {
        showPage(signedOutRows)
        onNodeWithContentDescription("Parrot Cloud, Signed out").assertExists()
        onAllNodesWithText("Signed out").assertCountEquals(0)
    }

    @Test
    fun aServerCardTitleAndStatusAreOneNode() = runComposeUiTest {
        showPage(signedOutRows, servers = listOf(audiobooks))
        onNodeWithContentDescription("Home audiobooks, Connected · rok").assertExists()
        onAllNodesWithText("Connected · rok").assertCountEquals(0)
    }

    @Test
    fun cloudKeepsTheEmailWhileSyncingFailedOrOffline() {
        for ((state, words) in listOf(SourceState.Syncing to "Syncing…", SourceState.Failed to "Connection failed", SourceState.Offline to "Needs internet")) {
            runComposeUiTest {
                showPage(signedOutRows + ("cloud" to IntegrationSourceUi(state, "reader@example.org")))
                onNodeWithContentDescription("Parrot Cloud, $words · reader@example.org").assertExists()
            }
        }
    }

    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun aFailedRowAndACardAreAPoliteLiveRegion() = runComposeUiTest {
        showPage(signedOutRows + ("cloud" to IntegrationSourceUi(SourceState.Failed, "reader@example.org")))
        onNodeWithContentDescription("Parrot Cloud, Connection failed · reader@example.org").assert(polite)
    }

    @Test
    fun aConnectedRowIsAPoliteLiveRegionToo() = runComposeUiTest {
        showPage(signedOutRows + ("cloud" to IntegrationSourceUi(SourceState.Connected, "reader@example.org")))
        onNodeWithContentDescription("Parrot Cloud, Connected · reader@example.org").assert(polite)
    }
}
