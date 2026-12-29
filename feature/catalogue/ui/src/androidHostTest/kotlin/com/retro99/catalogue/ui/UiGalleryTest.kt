package com.retro99.catalogue.ui


import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.retro99.base.ui.testing.Shot
import com.retro99.base.ui.testing.captureGallery
import com.retro99.catalogue.ui.add.CatalogueAddDialog
import com.retro99.catalogue.ui.add.CatalogueAddFlow
import com.retro99.catalogue.ui.add.CatalogueAddStore
import com.retro99.catalogue.ui.add.CatalogueAddViewState
import com.retro99.catalogue.ui.add.CatalogueValidation
import com.retro99.catalogue.ui.browse.CatalogueBrowseActions
import com.retro99.catalogue.domain.AcquisitionFailureReason
import com.retro99.catalogue.domain.AcquisitionState
import com.retro99.catalogue.ui.browse.CatalogueSignInState
import com.retro99.catalogue.ui.browse.book
import com.retro99.catalogue.ui.downloads.CatalogueDownloadsContent
import com.retro99.catalogue.ui.downloads.downloadFixture
import com.retro99.catalogue.ui.downloads.downloadsRows
import com.retro99.catalogue.ui.publication.BookMainAction
import com.retro99.catalogue.ui.publication.CatalogueBookActions
import com.retro99.catalogue.ui.publication.CatalogueBookContentScreen
import com.retro99.catalogue.ui.publication.CatalogueBookState
import com.retro99.catalogue.ui.publication.bookFileGroups
import com.retro99.catalogue.ui.browse.SignInSheet
import com.retro99.catalogue.ui.sources.CatalogueAccountState
import com.retro99.catalogue.ui.sources.CatalogueAddDialogs
import com.retro99.catalogue.ui.sources.CatalogueAddScreenContent
import com.retro99.catalogue.ui.sources.ConnectSourceScreen
import com.retro99.catalogue.ui.sources.CataloguePreset
import com.retro99.catalogue.ui.sources.CatalogueSourceRow
import com.retro99.catalogue.ui.sources.CatalogueSourcesContent
import com.retro99.catalogue.ui.sources.CatalogueSourcesViewState
import com.retro99.catalogue.ui.sources.PresetDetailScreen
import com.retro99.catalogue.ui.settings.CatalogueSettingsContent
import com.retro99.catalogue.ui.settings.CatalogueSettingsSource
import com.retro99.catalogue.ui.settings.CatalogueSettingsState
import com.retro99.catalogue.ui.add.DiscardPrompt
import com.retro99.server.api.CatalogueAccessStatus
import com.retro99.server.api.CatalogueLastCheck
import com.retro99.server.api.ServerAccessState
import com.retro99.catalogue.ui.starter.StarterBooksRowContent
import com.retro99.catalogue.ui.starter.shippedStarterBooksState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerType
import androidx.compose.ui.Modifier
import com.retro99.server.api.OpdsAccountDetails
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class UiGalleryTest {

    @Test
    fun confirmPasswordOverHttp() = captureGallery("70") {
        val flow = CatalogueAddFlow({ _, _ -> CatalogueValidation.NeedsBasic }, store, allowHttp = true)
            CatalogueAddDialogs(
            CatalogueAddViewState(address = "http://calibre.local/feed", dialog = CatalogueAddDialog.PasswordHttpLocal),
            flow, {}, rememberCoroutineScope(),
        )
    }

    @Test
    fun browseSignIn() = captureGallery("77") {
        SignInSheet("Home Calibre", CatalogueSignInState(), CatalogueBrowseActions(), "this phone")
    }

    @Test
    fun browseSignInOverHttp() = captureGallery("79") {
        SignInSheet("Home Calibre", CatalogueSignInState(askPlainHttp = true), CatalogueBrowseActions(), "this phone")
    }

    @Test
    fun freeBooks() = captureGallery("61") {
        val gutenberg = CataloguePreset("gutenberg", "Project Gutenberg", "https://www.gutenberg.org/ebooks.opds/", "", "Classics in the public domain.", "No account needed", false, null)
        val standard = CataloguePreset("standard", "Standard Ebooks", "https://standardebooks.org/feeds/opds", "", "Carefully produced editions.", "Patron account needed", true, null)
        val added = CatalogueSourceRow(ServerConfig("g", "Project Gutenberg", ServerType.Opds, gutenberg.address, 0L), "gutenberg.org", CatalogueAccountState.Public, null)
        CatalogueSourcesContent(
            viewState = CatalogueSourcesViewState(catalogues = listOf(added), presets = listOf(gutenberg, standard), isLoadingPresets = false),
            onBack = {}, onDownloads = {}, onCatalogueClick = {}, onPublicCatalogue = {}, onPresetClick = {}, onConnectClick = {}, modifier = Modifier,
            starterBooks = {
                StarterBooksRowContent(
                    shippedStarterBooksState(),
                    onOpen = {},
                )
            },
        )
    }

    @Test
    fun connectSource() = captureGallery("connect-source") {
        ConnectSourceScreen(onBack = {}, onChoose = {}, webdav = true, dropbox = true)
    }

    @Test
    fun addCatalogue() = captureGallery("62") {
        val flow = remember { CatalogueAddFlow({ _, _ -> CatalogueValidation.Accepted() }, store, allowHttp = true) }
        val state by flow.state.collectAsState()
        CatalogueAddScreenContent(state, flow, onBack = {}, modifier = Modifier, scope = rememberCoroutineScope(), requestErrorFocus = false)
    }

    @Test
    fun presetDetail() = captureGallery("63") {
        val standard = CataloguePreset("standard", "Standard Ebooks", "https://standardebooks.org/feeds/opds", "Carefully produced editions of public-domain classics.", "Carefully produced editions.", "Patron account needed", true, "https://standardebooks.org/about")
        PresetDetailScreen(preset = standard, isChecking = false, error = null, onBack = {}, onAdd = {}, onTerms = {}, modifier = Modifier)
    }

    @Test
    fun catalogueSettings() = captureGallery("83") {
        val config = ServerConfig("home", "Home Calibre", ServerType.Opds, "https://books.home.lan:8443/opds/v1.2/catalog?library=fiction&apikey=7f3c9a12e4b8", 0L)
        val source = CatalogueSettingsSource("p", config, CatalogueAccessStatus(ServerAccessState.SignedIn("rok"), CatalogueLastCheck(1_000L)), "rok")
        CatalogueSettingsContent(CatalogueSettingsState(source = source, loading = false), now = 1_000L, deviceName = "this phone")
    }

    @Test
    fun discardFormQuestion() = captureGallery("catalogue-discard-form") {
        DiscardPrompt("Discard this catalogue?", "The address and details you typed aren’t saved.", onKeep = {}, onDiscard = {})
    }

    @Test
    fun discardSheetQuestion() = captureGallery("catalogue-discard-sheet") {
        DiscardPrompt("Discard your changes?", "What you typed here isn’t saved.", onKeep = {}, onDiscard = {})
    }

    @Test
    fun catalogueBookPage() = captureGallery("80") {
        val publication = book("Pride and Prejudice")
        val groups = bookFileGroups(listOf(publication))
        CatalogueBookContentScreen("test-source", CatalogueBookState(catalogueName = "Project Gutenberg", book = publication, groups = groups, selectedOrdinal = 1, action = BookMainAction.Download(groups.first().files.first())), CatalogueBookActions())
    }

    @Test
    fun preparingCataloguePublication() = captureGallery("catalogue-preparing-publication") {
        val publication = book("Pride and Prejudice")
        val groups = bookFileGroups(listOf(publication))
        CatalogueBookContentScreen("test-source", CatalogueBookState(catalogueName = "Wikisource", book = publication,
            groups = groups, selectedOrdinal = 1, action = BookMainAction.Preparing(groups.single().files.single())))
    }

    @Test
    fun immediateAddNightReferences() {
        val publication = book("Frankenstein", author = "Mary Shelley", year = "1818").copy(languages = listOf("en"))
        val groups = bookFileGroups(listOf(publication))
        val file = groups.single().files.single()
        for (action in listOf(BookMainAction.Download(file), BookMainAction.Preparing(file))) {
            val id = if (action is BookMainAction.Preparing) "catalogue-preparing-publication" else "80"
            captureGallery(id, Shot.PhoneNight) {
                CatalogueBookContentScreen("test-source", CatalogueBookState(catalogueName = "Wikisource", book = publication,
                    groups = groups, selectedOrdinal = 1, action = action))
            }
        }
    }

    @Test
    fun savedCataloguePublication() = captureGallery("catalogue-saved-publication") {
        val publication = book("Pride and Prejudice")
        CatalogueBookContentScreen("test-source", CatalogueBookState(catalogueName = "Wikisource", book = publication,
            action = BookMainAction.Done("saved-edition")), justAdded = true)
    }

    @Test
    fun catalogueConversionLimit() {
        val publication = book("Catalogue Conversion Sample")
        val failure = downloadFixture(AcquisitionState.Failed(AcquisitionFailureReason.ConversionTooLarge))
            .copy(title = "Catalogue Conversion Sample", catalogueName = "MOBI test catalogue", expectedSizeBytes = 130L shl 20)
        for (shot in listOf(Shot.PhoneDay, Shot.PhoneNight)) {
            captureGallery("catalogue-conversion-limit-book", shot) {
                CatalogueBookContentScreen("test-source", CatalogueBookState(
                    catalogueName = failure.catalogueName,
                    book = publication,
                    action = BookMainAction.Failed(failure),
                ))
            }
            captureGallery("catalogue-conversion-limit-downloads", shot) {
                CatalogueDownloadsContent(downloadsRows(listOf(failure)))
            }
        }
    }

    @Test
    fun catalogueDownloads() = captureGallery("82") {
        val rows = listOf(
            downloadFixture(AcquisitionState.Done, "done"), downloadFixture(AcquisitionState.Downloading, "running"),
            downloadFixture(AcquisitionState.Failed(AcquisitionFailureReason.Connection), "failed"), downloadFixture(AcquisitionState.Waiting, "waiting"),
        )
        CatalogueDownloadsContent(downloadsRows(rows), deviceName = "this phone")
    }
}

private val store = object : CatalogueAddStore {
    override suspend fun existingAddresses(): Set<String> = emptySet()
    override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String =
        error("Capturing a dialog does not add a catalogue")
}
