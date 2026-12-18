package com.retro99.catalogue.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.catalogue.ui.add.CatalogueAddFlow
import com.retro99.catalogue.ui.add.CatalogueAddStore
import com.retro99.catalogue.ui.add.CatalogueValidation
import com.retro99.catalogue.ui.browse.CatalogueBookRow
import com.retro99.catalogue.ui.browse.CatalogueBrowseActions
import com.retro99.catalogue.ui.browse.CatalogueBrowseContent
import com.retro99.catalogue.ui.downloads.DownloadAction
import com.retro99.catalogue.ui.downloads.ListDownloadState
import com.retro99.catalogue.ui.browse.CatalogueBrowseContentScreen
import com.retro99.catalogue.ui.browse.CatalogueBrowseState
import com.retro99.catalogue.ui.browse.book
import com.retro99.catalogue.ui.publication.BookBlocked
import com.retro99.catalogue.ui.publication.BookMainAction
import com.retro99.catalogue.ui.publication.CatalogueBookActions
import com.retro99.catalogue.ui.browse.CataloguePageFailure
import com.retro99.catalogue.ui.publication.CatalogueBookContentScreen
import com.retro99.catalogue.ui.publication.CatalogueBookState
import com.retro99.catalogue.ui.publication.bookFileGroups
import com.retro99.catalogue.ui.settings.CatalogueLibraryCard
import com.retro99.catalogue.ui.settings.CatalogueSettingsContent
import com.retro99.catalogue.ui.settings.CatalogueSettingsDialog
import com.retro99.catalogue.ui.settings.CatalogueSettingsSource
import com.retro99.catalogue.ui.settings.CatalogueSettingsState
import com.retro99.catalogue.ui.sources.CatalogueAccountState
import com.retro99.catalogue.ui.sources.CatalogueAddScreenContent
import com.retro99.catalogue.ui.sources.CatalogueSourceRow
import com.retro99.catalogue.ui.sources.CataloguePreset
import com.retro99.catalogue.ui.sources.CatalogueSourcesContent
import com.retro99.catalogue.ui.sources.CatalogueSourcesViewState
import com.retro99.catalogue.ui.starter.StarterBooksRowContent
import com.retro99.catalogue.ui.starter.shippedStarterBooksState
import com.retro99.server.api.CatalogueAccessStatus
import com.retro99.server.api.CatalogueAcquisitionAction
import com.retro99.server.api.CatalogueFileChoice
import com.retro99.server.api.CatalogueMediaType
import com.retro99.server.api.CatalogueUnavailableReason
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.ServerAccessState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pins what TalkBack gets from the catalogue controls fixed in the 2026-10-15 audit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogueAccessibilityTest {
    // Library modules have no manifest entry for ComponentActivity: register it before the rule launches it.
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @Composable () -> Unit) = rule.setContent { ParrotTheme(EmberMode.Day) { content() } }

    @Test
    fun searchInTheTopBarIsNamed() {
        show { CatalogueBrowseContentScreen(CatalogueBrowseState(catalogueName = "Gutenberg", searchText = "tolstoy", searchQuery = "tolstoy"), CatalogueBrowseActions()) }
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        rule.onNode(hasSetTextAction()).assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Search Gutenberg")))
    }

    @Test
    fun browseKeepsItsSearchControlWhenDownloadsAreActive() {
        show {
            CatalogueBrowseContentScreen(
                CatalogueBrowseState(catalogueName = "Gutenberg", searchAvailable = true, content = CatalogueBrowseContent.Loaded(books = emptyList())),
                CatalogueBrowseActions(),
            )
        }
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Search Gutenberg").assertCountEquals(1)
        rule.onNodeWithText("Downloads").assertDoesNotExist()
    }

    @Test
    fun returningFromAPublicationRestoresFocusToTheResultThatOpenedIt() {
        val listed = androidx.compose.runtime.mutableStateOf(true)
        val rows = listOf(
            CatalogueBookRow("first", "First edition", "Author", null, false, null),
            CatalogueBookRow("second", "Second edition", "Author", null, false, null, ListDownloadState.DetailsOnly),
        )
        show {
            val visits = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            if (listed.value) visits.SaveableStateProvider("listing") {
                CatalogueBrowseContentScreen(
                    CatalogueBrowseState(catalogueName = "Wikisource", content = CatalogueBrowseContent.Loaded(books = rows)),
                    CatalogueBrowseActions(onOpenBook = { listed.value = false }),
                )
            } else com.retro99.base.ui.compose.EmberButton("Back to results", { listed.value = true })
        }
        rule.onNodeWithContentDescription("Add First edition to library").assertExists()
        rule.onNodeWithContentDescription("Add Second edition to library").assertDoesNotExist()
        val openSecond = rule.onNode(hasContentDescription("Second edition", substring = true) and !hasContentDescription("Add", substring = true))
        openSecond.requestFocus()
        openSecond.performClick()
        rule.onNodeWithText("Back to results").performClick()
        openSecond.assertIsFocused()
    }

    @Test
    fun theBookPageKeepsItsToolbarWhenADownloadStarts() {
        show { CatalogueBookContentScreen("test-source", CatalogueBookState(book = book("Treasure Island"), action = BookMainAction.Waiting(0)), CatalogueBookActions()) }
        rule.onNodeWithText("Downloads").assertDoesNotExist()
    }

    @Test
    fun aCatalogueWithoutSearchHasItsOwnSentenceAndClearsTheSearch() {
        var cleared = 0
        show {
            CatalogueBrowseContentScreen(
                CatalogueBrowseState(catalogueName = "Gutenberg", searchQuery = "tolstoy", content = CatalogueBrowseContent.Failed(CataloguePageFailure.SearchUnsupported)),
                CatalogueBrowseActions(onClearSearch = { cleared++ }),
            )
        }
        rule.onNodeWithText("Search isn’t available in this catalogue.").assertExists()
        rule.onNodeWithText("You can still browse its pages.").assertExists()
        rule.onAllNodesWithText("Couldn't open this page").assertCountEquals(0)
        rule.onAllNodesWithText("Go back").assertCountEquals(0)
        rule.onNodeWithText("Clear search").performClick()
        assertEquals(1, cleared)
    }

    @Test
    fun aBrowserThatNeedsTheConnectorCanGoBack() {
        var back = 0
        show {
            CatalogueBrowseContentScreen(
                CatalogueBrowseState(catalogueName = "Gutenberg", content = CatalogueBrowseContent.Failed(CataloguePageFailure.NeedsConnector)),
                CatalogueBrowseActions(onBack = { back++ }),
            )
        }
        rule.onNodeWithText("Go back").performClick()
        assertEquals(1, back)
    }

    private fun showFailedRow(action: DownloadAction, onRetry: (String) -> Unit = {}) {
        val row = CatalogueBookRow("treasure", "Treasure Island", "R. L. Stevenson", null, false, null, ListDownloadState.Failed(action))
        show {
            CatalogueBrowseContentScreen(
                CatalogueBrowseState(catalogueName = "Gutenberg", content = CatalogueBrowseContent.Loaded(books = listOf(row))),
                CatalogueBrowseActions(onRetryDownload = onRetry),
            )
        }
    }

    @Test
    fun aRetryableFailedRowOffersRetryNamedForTheBook() {
        val retried = mutableListOf<String>()
        showFailedRow(DownloadAction.Retry) { retried += it }
        rule.onNodeWithText("Couldn't download", useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("Retry Treasure Island").performClick()
        assertEquals(listOf("treasure"), retried)
        rule.onAllNodesWithContentDescription("Start downloading Treasure Island again").assertCountEquals(0)
    }

    @Test
    fun anInterruptedRowOffersStartAgainNotRetry() {
        showFailedRow(DownloadAction.StartAgain)
        rule.onNodeWithContentDescription("Start downloading Treasure Island again").assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Retry Treasure Island").assertCountEquals(0)
    }

    private fun assertNoButtonOnFailedRow(action: DownloadAction) {
        showFailedRow(action)
        rule.onNodeWithText("Couldn't download", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithContentDescription("Retry Treasure Island").assertCountEquals(0)
        rule.onAllNodesWithContentDescription("Start downloading Treasure Island again").assertCountEquals(0)
        rule.onAllNodesWithContentDescription("Cancel download of Treasure Island").assertCountEquals(0)
    }

    @Test
    fun aSignInFailureHasNoRetryOnTheRow() = assertNoButtonOnFailedRow(DownloadAction.SignIn)

    @Test
    fun aDismissOnlyFailureHasNoRetryOnTheRow() = assertNoButtonOnFailedRow(DownloadAction.Dismiss)

    @Test
    fun webdavNeedsAccountIsASwitchThatSaysItsState() {
        val flow = CatalogueAddFlow({ _, _ -> CatalogueValidation.Accepted() }, NoStore, allowHttp = true, kind = ServerType.Webdav)
        show {
            val state by flow.state.collectAsState()
            CatalogueAddScreenContent(state, flow, onBack = {}, modifier = Modifier, scope = rememberCoroutineScope(), requestErrorFocus = false)
        }
        val switch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        rule.onAllNodes(switch).assertCountEquals(1)
        rule.onNode(switch).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            // No hand-made "on"/"off" in the label: TalkBack says the state from ToggleableState.
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
            .performSemanticsAction(SemanticsActions.OnClick) // what a TalkBack double tap sends
        rule.onNode(switch).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
    }

    private val publicCatalogue =
        ServerConfig("test-public", "Test public catalogue", ServerType.Opds, "https://example.test/opds", 0L)

    private fun preset(id: String, name: String, address: String, needsAccount: Boolean = false) = CataloguePreset(
        id = id, name = name, address = address, description = "", shortDescription = "About $name", accountLabel = if (needsAccount) "Patron account needed" else "No account needed",
        needsAccount = needsAccount, termsUrl = null,
    )

    private fun showFreeBooks(
        added: Boolean,
        onCatalogueClick: (CatalogueSourceRow) -> Unit = {},
        onPresetClick: (CataloguePreset) -> Unit = {},
        onPublicCatalogue: (String) -> Unit = {},
        onConnect: () -> Unit = {},
        downloads: Int = 0,
        onDownloads: () -> Unit = {},
    ) {
        val row = CatalogueSourceRow(publicCatalogue, "example.test", CatalogueAccountState.Public, null)
        show {
            CatalogueSourcesContent(
                viewState = CatalogueSourcesViewState(
                    catalogues = if (added) listOf(row, row.copy(config = publicCatalogue.copy(id = "custom", name = "My book club", baseUrl = "https://club.test/feed"))) else emptyList(),
                    presets = listOf(preset("added", "Added catalogue", publicCatalogue.baseUrl), preset("patron", "Patron catalogue", "https://patron.test/opds", needsAccount = true)),
                    isLoadingPresets = false,
                    activeOrFailedDownloads = downloads,
                ),
                onBack = {},
                onDownloads = onDownloads,
                onCatalogueClick = onCatalogueClick,
                onPresetClick = onPresetClick,
                onPublicCatalogue = onPublicCatalogue,
                onConnectClick = onConnect,
                modifier = Modifier,
                starterBooks = { Text("CLASSICS SHELF") },
            )
        }
    }

    @Test
    fun downloadsHistoryReturnsToItsHub() {
        var back = 0
        show { com.retro99.catalogue.ui.downloads.CatalogueDownloadsContent(emptyList(), onBack = { back++ }) }
        rule.onNodeWithText("Library").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, back)
    }

    @Test
    fun downloadsHistoryOpensFromAnEmptyHub() {
        var opened = 0
        showFreeBooks(added = false, onDownloads = { opened++ })
        rule.onAllNodesWithText("Downloads").assertCountEquals(1)
        rule.onNodeWithText("Downloads").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun activeDownloadsUseTheSameHubEntry() {
        var opened = 0
        showFreeBooks(added = true, downloads = 2, onDownloads = { opened++ })
        rule.onAllNodesWithText("Downloads").assertCountEquals(1)
        rule.onNodeWithContentDescription("Downloads, 2 active or failed").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun freeBooksHasOneLeadTheClassicsShelfAndMarksOnlyAccountExceptions() {
        showFreeBooks(added = false)
        rule.onNodeWithText("Catalogues").assertIsDisplayed()
        rule.onNodeWithText("Public sources", ignoreCase = true).assertExists()
        rule.onNodeWithText("Account required", ignoreCase = true).assertExists()
        rule.onNodeWithText("CLASSICS SHELF").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Patron account needed").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("In your sources").assertCountEquals(0)
        rule.onAllNodesWithText("Saved").assertCountEquals(0)
        rule.onAllNodesWithText("Another catalogue").assertCountEquals(0)
    }

    @Test
    fun aPublicProviderOpensResultsAndAnAccountProviderOpensItsSetup() {
        val browsed = mutableListOf<String>()
        val configured = mutableListOf<String>()
        showFreeBooks(added = false, onPublicCatalogue = { browsed += it }, onPresetClick = { configured += it.id })
        rule.onNodeWithText("Added catalogue").performScrollTo().performClick()
        rule.onNodeWithText("Patron catalogue").performScrollTo().performClick()
        assertEquals(listOf(preset("added", "Added catalogue", publicCatalogue.baseUrl).publicSourceId), browsed)
        assertEquals(listOf("patron"), configured)
    }

    @Test
    fun aSavedCatalogueUsesItsSavedNameAndOpensDirectlyWithoutADuplicateDiscoveryRow() {
        val opened = mutableListOf<String>()
        val picked = mutableListOf<String>()
        showFreeBooks(added = true, onCatalogueClick = { opened += it.config.id }, onPresetClick = { picked += it.id })
        rule.onNodeWithText("Saved", ignoreCase = true).assertExists()
        rule.onNodeWithText("Added catalogue").assertDoesNotExist()
        rule.onNodeWithText("Test public catalogue").performClick()
        rule.onNodeWithText("My book club").performScrollTo().performClick()
        rule.onNodeWithText("Patron catalogue").performScrollTo().performClick()
        assertEquals(listOf("test-public", "custom"), opened)
        assertEquals(listOf("patron"), picked)
    }

    @Test
    fun freeBooksLinksToConnectingACatalogueByAddress() {
        var connected = 0
        showFreeBooks(added = false, onConnect = { connected++ })
        rule.onNodeWithText("Enter catalogue address").performScrollTo().performClick()
        assertEquals(1, connected)
    }

    @Test
    fun catalogueSettingsDescribeSavedAccountDetails() {
        val source = CatalogueSettingsSource(
            profileId = "test-profile",
            config = publicCatalogue,
            status = CatalogueAccessStatus(access = ServerAccessState.SignedIn("reader")),
            accountName = "reader",
        )
        show { CatalogueSettingsContent(CatalogueSettingsState(source = source, loading = false)) }
        rule.onAllNodesWithText("Saved account: reader").assertCountEquals(1)
        rule.onNodeWithText("Saved on this phone only.").assertExists()
        rule.onNodeWithText("Signed in as reader").assertDoesNotExist()
    }

    @Test
    fun catalogueSettingsStateTheAccountOnceAndTheStatusAsReady() {
        val source = CatalogueSettingsSource("test-profile", publicCatalogue, CatalogueAccessStatus(access = ServerAccessState.SignedIn("reader")), "reader")
        show { CatalogueSettingsContent(CatalogueSettingsState(source = source, loading = false), deviceName = "this phone") }
        rule.onNodeWithText("Ready").assertExists()
        rule.onAllNodesWithText("Saved account: reader").assertCountEquals(1)
    }

    @Test
    fun catalogueSettingsHaveOneConnectionCardInsteadOfAnAdvancedRow() {
        val source = CatalogueSettingsSource("test-profile", publicCatalogue, CatalogueAccessStatus(), null)
        show { CatalogueSettingsContent(CatalogueSettingsState(source = source, loading = false), deviceName = "this phone") }
        rule.onNodeWithText("Connection").assertExists()
        listOf("Address", "Edit address", "Custom headers", "Home Wi-Fi address").forEach { rule.onNodeWithText(it).performScrollTo().assertExists() }
        rule.onNodeWithText("Advanced").assertDoesNotExist()
        rule.onNodeWithText("Not needed to browse.").assertExists()
        rule.onNodeWithText("On · Browsing and downloads work").assertExists()
        rule.onNodeWithText("Custom headers").performClick()
        rule.onNodeWithText("Optional. Sent with every request to this server, for a proxy or login in front of it.").assertExists()
    }

    @Test
    fun aCatalogueThatAsksForSignInSaysSoInTheAccountStatement() {
        val source = CatalogueSettingsSource("test-profile", publicCatalogue, CatalogueAccessStatus(access = ServerAccessState.SignInNeeded), null)
        show { CatalogueSettingsContent(CatalogueSettingsState(source = source, loading = false), deviceName = "this phone") }
        rule.onNodeWithText("This catalogue asks for one.").assertExists()
        rule.onNodeWithText("Not needed to browse.").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLongestBundledEditionHasAReadableFullCaption() {
        show { StarterBooksRowContent(shippedStarterBooksState(), onOpen = {}) }
        val title = "The Adventures of Sherlock Holmes"
        rule.onNodeWithContentDescription("$title, Arthur Conan Doyle").assertExists()
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onAllNodesWithText(title, useUnmergedTree = true).fetchSemanticsNodes()
            .forEach { it.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) }
        val caption = layouts.single { it.layoutInput.style.fontSize.value == 14f }
        assertEquals(title.length, caption.getLineEnd(caption.lineCount - 1, visibleEnd = true))
        assertFalse("The caption must fit the complete title", caption.isLineEllipsized(caption.lineCount - 1))
    }

    @Test
    fun onEinkTheLibraryCardsTypeLabelIsNotBelowThirteenSp() {
        rule.setContent {
            ParrotTheme(EmberMode.Eink) {
                CatalogueLibraryCard(publicCatalogue, listOf(publicCatalogue), CatalogueAccessStatus(), onDetails = {}, onAction = {})
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("Book catalogue").fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(results)
        assertTrue(results.single().layoutInput.style.fontSize.value >= 13f)
    }

    @Test
    fun theRemoveQuestionNamesWhatLeavesWhatStopsAndWhatStays() {
        val source = CatalogueSettingsSource("test-profile", publicCatalogue, CatalogueAccessStatus(), null)
        show { CatalogueSettingsContent(CatalogueSettingsState(source = source, loading = false, dialog = CatalogueSettingsDialog.RemoveCatalogue, downloadedBooks = 3, unfinishedDownloads = 2), deviceName = "this phone") }
        rule.onNodeWithText("It leaves your sources, and its account details and headers are deleted from this phone. 2 unfinished downloads are cancelled. The 3 books you downloaded from it stay in your library.").assertExists()
    }

    @Test
    fun downloadedAudiobookOffersListenWithAnAccessibleName() {
        var opened = 0
        showDownloadedPublication(CatalogueMediaType("audio", "mpeg", emptyMap())) { opened++ }
        rule.onNodeWithText("Listen").assertIsDisplayed()
        rule.onNodeWithContentDescription("Listen to Treasure Island").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun aSavedEbookOffersOnlyReadAndAQuietLibraryStatus() {
        var opened = 0
        showDownloadedPublication(CatalogueMediaType("application", "epub+zip", emptyMap())) { opened++ }
        rule.onNodeWithText("In your Library").assertExists()
        rule.onNodeWithText("Show in library").assertDoesNotExist()
        rule.onNodeWithText("Read").assertIsDisplayed()
        rule.onNodeWithContentDescription("Read Treasure Island").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun savedCopyStillOpensWhenOptionalCatalogueMetadataTimesOut() {
        var opened = 0
        val state = CatalogueBookState(book = book("Treasure Island"), action = BookMainAction.Done("saved-edition"),
            loadFailed = true, loadContent = CatalogueBrowseContent.Failed(CataloguePageFailure.TimedOut))
        show { CatalogueBookContentScreen("test-source", state, CatalogueBookActions(onRead = { opened++ })) }
        rule.onNodeWithContentDescription("Read Treasure Island").assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    private fun startAddingWithKeyboard(onRead: () -> Unit = {}): androidx.compose.runtime.MutableState<BookMainAction> {
        val book = book("Treasure Island")
        val groups = bookFileGroups(listOf(book))
        val action = androidx.compose.runtime.mutableStateOf<BookMainAction>(BookMainAction.Download(groups.single().files.single()))
        show {
            CatalogueBookContentScreen("test-source", CatalogueBookState(book = book, groups = groups, selectedOrdinal = 1, action = action.value),
                CatalogueBookActions(onDownload = { action.value = BookMainAction.Preparing(groups.single().files.single()) }, onRead = onRead), justAdded = action.value is BookMainAction.Done)
        }
        rule.onNodeWithText("Add to library").requestFocus()
        rule.onNodeWithText("Add to library").performClick()
        rule.onNodeWithContentDescription("Preparing to add…")
            .assertIsFocused().assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule.onNodeWithText("Available offline after download").assertIsDisplayed()
        return action
    }

    @Test
    fun addingAnEditionNamesItOnThePublicationAndReadBecomesItsOnlyAction() {
        var opened = 0
        val action = startAddingWithKeyboard { opened++ }
        rule.runOnIdle { action.value = BookMainAction.Adding }
        rule.onNodeWithText("Adding to Library…").assertExists()
        rule.runOnIdle { action.value = BookMainAction.Done("saved-edition") }
        rule.onNodeWithText("“Treasure Island” added to Library").assertExists()
        rule.onNodeWithText("Show in library").assertDoesNotExist()
        rule.onNodeWithText("Read").assertIsFocused().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun completionLeavesFocusOnBackWhenTheReaderMovedThereDuringTheTransfer() {
        val action = startAddingWithKeyboard()
        rule.onNodeWithContentDescription("Back").requestFocus()
        rule.runOnIdle { action.value = BookMainAction.Done("saved-edition") }
        rule.onNodeWithText("Read").assertExists()
        rule.onNodeWithContentDescription("Back").assertIsFocused()
    }

    @Test
    fun downloadButtonSaysWhereTheBookGoes() {
        val publication = book("Treasure Island")
        val state = CatalogueBookState(catalogueName = "Wikisource", book = publication, groups = bookFileGroups(listOf(publication)), selectedOrdinal = 1,
            action = BookMainAction.Download(bookFileGroups(listOf(publication)).first().files.first()))
        show { CatalogueBookContentScreen("test-source", state, CatalogueBookActions()) }
        rule.onNodeWithText("Add to library").assertIsDisplayed()
        rule.onNodeWithText("Wikisource").assertIsDisplayed()
        rule.onNodeWithText("Format · EPUB").assertIsDisplayed()
        rule.onNodeWithText("Available offline after download").assertIsDisplayed()
    }

    @Test
    fun bundledBookIsAlreadyAvailableOfflineBeforeAdding() {
        val publication = book("Treasure Island")
        val groups = bookFileGroups(listOf(publication))
        val state = CatalogueBookState(book = publication, groups = groups, action = BookMainAction.Download(groups.single().files.single()))
        show { CatalogueBookContentScreen(com.retro99.server.api.PublicCatalogueSources.BUNDLED_ID, state) }
        rule.onNodeWithText("Available offline").assertIsDisplayed()
        rule.onNodeWithText("Available offline after download").assertDoesNotExist()
    }

    @Test
    fun checkingFilesIsAnnouncedAndDoesNotOfferAdd() {
        val action = androidx.compose.runtime.mutableStateOf<BookMainAction>(BookMainAction.CheckingFiles)
        show { CatalogueBookContentScreen("test-source", CatalogueBookState(book = book("Treasure Island", files = 0), action = action.value)) }
        rule.onNodeWithText("Checking available files…").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule.onNodeWithText("Add to library").assertDoesNotExist()
        rule.runOnIdle { action.value = BookMainAction.NoDownload }
        rule.onNodeWithText("No downloadable edition available").assertIsDisplayed()
        rule.onNodeWithText("Checking available files…").assertDoesNotExist()
        rule.onNodeWithText("Add to library").assertDoesNotExist()
    }

    @Test
    fun bookDetailNamesTheLocalNetworkHostBeforeTheReaderChoosesToOpenIt() {
        var opened = 0
        var dismissed = 0
        val state = CatalogueBookState(book = book("Treasure Island"), catalogueName = "Wikisource", localNetworkHost = "192.168.1.12")
        show {
            CatalogueBookContentScreen("test-source", state, CatalogueBookActions(
                onConfirmLocalNetwork = { opened++ }, onDismissLocalNetwork = { dismissed++ },
            ))
        }
        rule.onNodeWithText("Open a device on your network?").assertIsDisplayed()
        rule.onNodeWithText("192.168.1.12").assertIsDisplayed()
        rule.onNodeWithText("Don't open").performClick()
        assertEquals(1, dismissed)
        assertEquals(0, opened)
        rule.onNodeWithText("Open").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun aBookSoldElsewhereNamesTheProviderAndSaysItOpensInTheBrowser() {
        var opened = ""
        val blocked = BookMainAction.Blocked(BookBlocked(CatalogueUnavailableReason.Sold, "Riverbend Books", "https://provider.example/book", null))
        show { CatalogueBookContentScreen("test-source", CatalogueBookState(book = book("Treasure Island"), action = blocked), CatalogueBookActions(onProvider = { opened = it })) }
        rule.onAllNodesWithText("Download", substring = true).filter(!hasContentDescription("Downloads")).assertCountEquals(0)
        rule.onNodeWithText("Open on Riverbend Books").assertIsDisplayed()
        rule.onNodeWithContentDescription("Open Riverbend Books page, opens in browser").performClick()
        assertEquals("https://provider.example/book", opened)
    }

    private fun showDownloadedPublication(mediaType: CatalogueMediaType, onOpen: () -> Unit) {
        val publication = book("Treasure Island").let { book ->
            val link = book.acquisitionChoices.single().link.copy(mediaType = mediaType)
            book.copy(acquisitionChoices = listOf(CatalogueFileChoice(link, CatalogueAcquisitionAction.Download(link), isOpenable = true)))
        }
        val state = CatalogueBookState(
            book = publication,
            groups = bookFileGroups(listOf(publication)),
            selectedOrdinal = 1,
            action = BookMainAction.Done("imported-book", audiobook = mediaType.type == "audio"),
        )
        show { CatalogueBookContentScreen("test-source", state, CatalogueBookActions(onRead = onOpen)) }
    }

    private object NoStore : CatalogueAddStore {
        override suspend fun existingAddresses(): Set<String> = emptySet()
        override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String = "id"
    }
}
