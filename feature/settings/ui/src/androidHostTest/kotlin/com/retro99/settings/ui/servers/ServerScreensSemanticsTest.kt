package com.retro99.settings.ui.servers

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerType
import com.retro99.settings.ui.servers.model.ServerUiModel
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Servers screens: the title is a heading, the name's initial tile is not read out. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerScreensSemanticsTest {

    @Before
    fun registerActivity() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @Test
    fun headerTitleIsAHeadingAndTileIsSilent() = runComposeUiTest {
        setContent {
            ParrotTheme(EmberMode.Night) {
                Column {
                    ServerScreenHeader(title = "Libraries", onBack = {})
                    ServerTile(name = "kavita")
                }
            }
        }
        onNodeWithText("Libraries").assert(heading)
        onAllNodesWithText("K").assertCountEquals(0)
    }

    @Test
    fun serverCardReadsEachPartOnce() = runComposeUiTest {
        val server = ServerWithStatusUiModel(
            ServerUiModel("st", "Home books", ServerType.Storyteller, "https://books.example.org"),
            ServerAuthState.Authenticated("st", "rok", 0),
        )
        setContent {
            ParrotTheme(EmberMode.Night) {
                ServerManagementScreenContent(
                    viewState = ServerManagementViewState(isLoading = false, servers = listOf(server)),
                    intentDispatcher = IntentDispatcher {}, failedLoginServerIds = emptySet(), onBack = {}, onOpenSyncAndBackup = {}, onSignOutOfParrotCloud = {},
                )
            }
        }
        // The row is one stop, "name, status"; no card label repeats name, host and status before it.
        onNode(hasContentDescription("Home books, Connected · rok") and hasClickAction()).assertExists()
        onAllNodes(hasContentDescription("books.example.org", substring = true)).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w400dp-h1200dp")
    fun noBulkSignOutForSignedOutSources() = runComposeUiTest {
        val server = libraryServer("st", "Home books").copy(authState = ServerAuthState.NotAuthenticated("st"))
        setContent {
            ParrotTheme(EmberMode.Night) {
                ServerManagementScreenContent(
                    viewState = ServerManagementViewState(isLoading = false, servers = listOf(server)),
                    intentDispatcher = IntentDispatcher {},
                    failedLoginServerIds = emptySet(),
                    onBack = {},
                    onOpenSyncAndBackup = {},
                    onSignOutOfParrotCloud = {},
                )
            }
        }
        onNodeWithText("Sign out of everything…").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w400dp-h1200dp")
    fun bulkSignOutExplainsWhatItDoesWhenThereIsAConnection() = runComposeUiTest {
        setContent {
            ParrotTheme(EmberMode.Night) {
                ServerManagementScreenContent(
                    viewState = ServerManagementViewState(
                        isLoading = false,
                        servers = listOf(libraryServer("st", "Home books")),
                    ),
                    intentDispatcher = IntentDispatcher {},
                    failedLoginServerIds = emptySet(),
                    onBack = {},
                    onOpenSyncAndBackup = {},
                    onSignOutOfParrotCloud = {},
                )
            }
        }
        onNodeWithText("Sign out of everything…").performClick()
        onNodeWithText("You’ll be signed out of Home books", substring = true).assertExists()
        onNodeWithText("What stays: books downloaded", substring = true).assertExists()
        onNodeWithText("Books that are only in Parrot Cloud", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w640dp-h300dp")
    fun longRemovalWarningScrollsWithTheConsequenceBeforeTheTitles() = runComposeUiTest {
        val server = libraryServer("st", "Home books")
        setContent {
            ParrotTheme(EmberMode.Night) {
                ServerManagementScreenContent(
                    viewState = ServerManagementViewState(
                        isLoading = false,
                        servers = listOf(server),
                        notKeptDownloads = NotKeptDownloads(
                            server.server.id,
                            server.server.type,
                            (1..40).map { "Fixture book numbered $it." },
                        ),
                    ),
                    intentDispatcher = IntentDispatcher {},
                    failedLoginServerIds = emptySet(),
                    onBack = {},
                    onOpenSyncAndBackup = {},
                    onSignOutOfParrotCloud = {},
                )
            }
        }

        val warning = onNodeWithText("Fixture book numbered 40.", substring = true)
        val message = warning.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        val consequence = message.indexOf("downloads are deleted along with any audio prepared")
        val firstTitle = message.indexOf("Fixture book numbered 1.")
        assertTrue("The deletion warning must precede the titles", consequence in 0 until firstTitle)
        val scrollableWarning = onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyDescendant(hasText("Fixture book numbered 40.", substring = true)),
        )
        val verticalRange = scrollableWarning.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("The long warning must scroll beyond the visible area", verticalRange.maxValue() > 0f)
        onNodeWithText("Cancel").assertIsDisplayed()
        onNodeWithText("Remove anyway").assertIsDisplayed()
    }

    @Test
    fun openingFromAddBooksShowsTheDetailWhenServersAreAlreadyLoaded() = runComposeUiTest {
        val server = libraryServer("original", "First library")
        setContent {
            ParrotTheme(EmberMode.Night) {
                ServerManagementScreenContent(
                    viewState = ServerManagementViewState(isLoading = false, servers = listOf(server)),
                    intentDispatcher = IntentDispatcher {},
                    failedLoginServerIds = emptySet(),
                    onBack = {},
                    onOpenSyncAndBackup = {},
                    onSignOutOfParrotCloud = {},
                    openServerId = server.server.id,
                )
            }
        }
        onNode(hasText("First library") and heading).assertExists()
    }

    @Test
    fun changingToAnExistingAddressFromAddBooksKeepsBackToAddBooks() =
        checkDuplicateAddressBack(fromAddBooks = true)

    @Test
    fun changingToAnExistingAddressFromSettingsKeepsBackToTheServerList() =
        checkDuplicateAddressBack(fromAddBooks = false)

    private fun checkDuplicateAddressBack(fromAddBooks: Boolean) = runComposeUiTest {
        val original = libraryServer("original", "First library")
        val existing = libraryServer("existing", "Second library")
        val state = mutableStateOf(ServerManagementViewState())
        var callerBacks = 0
        setContent {
            ParrotTheme(EmberMode.Night) {
                ServerManagementScreenContent(
                    viewState = state.value,
                    intentDispatcher = IntentDispatcher {},
                    failedLoginServerIds = emptySet(),
                    onBack = { callerBacks++ },
                    onOpenSyncAndBackup = {},
                    onSignOutOfParrotCloud = {},
                    openServerId = original.server.id.takeIf { fromAddBooks },
                )
            }
        }
        waitForIdle()
        runOnIdle {
            state.value = ServerManagementViewState(isLoading = false, servers = listOf(original, existing))
        }
        if (!fromAddBooks) onNodeWithContentDescription("First library, Connected · reader").performClick()
        onNode(hasText("First library") and heading).assertExists()

        // The ViewModel reports the ID of the existing server when saving a duplicate address.
        runOnIdle { state.value = state.value.copy(alreadyAddedServerId = existing.server.id) }
        onNode(hasText("Second library") and heading).assertExists()
        onNodeWithContentDescription("Back").performClick()

        runOnIdle { assertEquals(if (fromAddBooks) 1 else 0, callerBacks) }
        if (!fromAddBooks) onNodeWithText("Sync & sources").assert(heading)
    }

    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun libraryServer(id: String, name: String) = ServerWithStatusUiModel(
        ServerUiModel(id, name, ServerType.Audiobookshelf, "https://$id.example.org"),
        ServerAuthState.Authenticated(id, "reader", 0),
    )

    @Test
    fun dropboxCardShowsNoAddress() = runComposeUiTest {
        setContent {
            ParrotTheme(EmberMode.Night) {
                Column {
                    ServerCardAddress(ServerType.Dropbox, "https://content.dropboxapi.com")
                    ServerCardAddress(ServerType.Storyteller, "https://books.example.org")
                }
            }
        }
        onAllNodesWithText("dropboxapi.com", substring = true).assertCountEquals(0)
        onNodeWithText("books.example.org").assertExists()
    }

    @Test
    fun parrotCloudSignOutDoesNotUseTheServerDialog() = runComposeUiTest {
        // Parrot Cloud's sign-out goes through the Cloud screen's dialog, which checks for
        // changes still waiting and offers Sync first; the plain server dialog skipped that.
        val cloud = ServerWithStatusUiModel(
            ServerUiModel("parrot-cloud", "Parrot Cloud", ServerType.ParrotCloud, "https://cloud.example.org"),
            ServerAuthState.Authenticated("parrot-cloud", "reader@example.org", 0),
        )
        var cloudSignOuts = 0
        setContent {
            ParrotTheme(EmberMode.Night) {
                ServerDetailScreen(
                    serverWithStatus = cloud, loginFailed = false, actionsEnabled = true,
                    intentDispatcher = IntentDispatcher {}, onBack = {}, onOpenSyncAndBackup = {},
                    onSignOutOfParrotCloud = { cloudSignOuts++ },
                )
            }
        }
        onNodeWithText("Sign out…").performScrollTo().performClick()
        onNodeWithText("Sign out of Parrot Cloud?").assertDoesNotExist()
        assertEquals(1, cloudSignOuts)
    }

    @Test
    fun detailPageOffersTryAgainWhenTheServerIsNotReachable() = runComposeUiTest {
        val server = ServerWithStatusUiModel(
            ServerUiModel("st", "Home books", ServerType.Storyteller, "http://10.255.255.1:1"),
            ServerAuthState.Authenticated("st", "rok", 0),
        )
        val sent = mutableListOf<ServerManagementIntent>()
        setContent {
            ParrotTheme(EmberMode.Night) {
                ServerDetailScreen(
                    serverWithStatus = server, loginFailed = false, unreachable = true, actionsEnabled = true,
                    intentDispatcher = IntentDispatcher { sent += it }, onBack = {}, onOpenSyncAndBackup = {},
                    onSignOutOfParrotCloud = {},
                )
            }
        }
        onNodeWithText("Try again").performScrollTo().performClick()
        assertEquals(listOf<ServerManagementIntent>(ServerManagementIntent.OnRecheckServer("st")), sent)
    }
}
