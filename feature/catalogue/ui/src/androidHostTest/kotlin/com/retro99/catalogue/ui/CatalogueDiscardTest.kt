package com.retro99.catalogue.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LeaveGuard
import com.retro99.base.ui.compose.LocalLeaveGuard
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.catalogue.ui.access.ServerAccessSection
import com.retro99.catalogue.ui.add.CatalogueAddFlow
import com.retro99.catalogue.ui.add.CatalogueAddStore
import com.retro99.catalogue.ui.add.CatalogueValidation
import com.retro99.catalogue.ui.add.differsFrom
import com.retro99.catalogue.ui.settings.CatalogueSettingsEditor
import com.retro99.catalogue.ui.sources.CatalogueAddFormHost
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.ServerType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** D10: leaving a form or an edit sheet that holds typed input asks first; an untouched one just leaves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogueDiscardTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var backs = 0
    private var discards = 0
    private val added = mutableListOf<String>()
    private val guard = LeaveGuard()

    private fun flow(kind: ServerType = ServerType.Opds) =
        CatalogueAddFlow({ _, _ -> CatalogueValidation.Accepted() }, NoStore, allowHttp = true, needsAccount = kind == ServerType.Webdav, kind = kind)

    private fun showForm(flow: CatalogueAddFlow) = rule.setContent {
        ParrotTheme(EmberMode.Day) {
            CompositionLocalProvider(LocalLeaveGuard provides guard) {
                CatalogueAddFormHost(flow, onBack = { backs++ }, onCatalogueAdded = { added += it }, onDiscarded = { discards++ })
            }
        }
    }

    private fun pressBack() = rule.onNode(hasContentDescription("Back")).performClick()

    @Test
    fun anUntouchedFormLeavesWithoutAsking() {
        showForm(flow())
        pressBack()
        assertEquals(1, backs)
        rule.onAllNodesWithText("Discard this catalogue?").assertCountEquals(0)
    }

    @Test
    fun aTypedAddressAsksAndKeepEditingKeepsTheForm() {
        val flow = flow()
        showForm(flow)
        rule.runOnIdle { flow.updateAddress("books.example") }
        pressBack()
        rule.onNodeWithText("Discard this catalogue?").assertExists()
        rule.onNodeWithText("The address and details you typed aren’t saved.").assertExists()
        assertEquals(0, backs)
        rule.onNodeWithText("Keep editing").performClick()
        rule.onAllNodesWithText("Discard this catalogue?").assertCountEquals(0)
        assertEquals(0, backs)
        assertEquals("books.example", flow.state.value.address)
    }

    @Test
    fun discardLeavesOnceAndTellsTheHost() {
        val flow = flow()
        showForm(flow)
        rule.runOnIdle { flow.updateAddress("books.example") }
        pressBack()
        rule.onNodeWithText("Discard").performClick()
        assertEquals(1, backs)
        assertEquals(1, discards)
    }

    @Test
    fun aWebdavFormAsksAboutTheServer() {
        val flow = flow(ServerType.Webdav)
        showForm(flow)
        rule.runOnIdle { flow.updateAddress("cloud.example") }
        pressBack()
        rule.onNodeWithText("Discard this server?").assertExists()
    }

    @Test
    fun openingTheAccountFieldsOrFlippingTheWebdavSwitchIsNotInput() {
        val opds = flow()
        showForm(opds)
        rule.onNodeWithText("Add account details (optional)").performClick()
        pressBack()
        assertEquals(1, backs)
        rule.onAllNodesWithText("Discard this catalogue?").assertCountEquals(0)

        val webdav = flow(ServerType.Webdav)
        rule.runOnIdle { webdav.updateNeedsAccount(false) }
        assertTrue(!webdav.state.value.differsFromOpened())
    }

    @Test
    fun aSiteHeaderLinkAsksAndRunsOnlyAfterDiscard() {
        val flow = flow()
        showForm(flow)
        var left = 0
        rule.runOnIdle { guard.guarded { left++ } }
        assertEquals(1, left)
        rule.runOnIdle { flow.updateAddress("books.example") }
        rule.runOnIdle { guard.guarded { left++ } }
        assertEquals(1, left)
        rule.onNodeWithText("Discard this catalogue?").assertExists()
        rule.onNodeWithText("Discard").performClick()
        assertEquals(2, left)
        assertEquals(0, backs)
    }

    @Test
    fun keepEditingRunsNothingButTheKeepCallbackAndKeepsTheForm() {
        val flow = flow()
        showForm(flow)
        rule.runOnIdle { flow.updateAddress("books.example") }
        var left = 0
        var kept = 0
        rule.runOnIdle { guard.guarded({ kept++ }) { left++ } }
        rule.onNodeWithText("Keep editing").performClick()
        assertEquals(0, left)
        assertEquals(1, kept)
        assertEquals(0, backs)
        assertEquals("books.example", flow.state.value.address)
        rule.onAllNodesWithText("Discard this catalogue?").assertCountEquals(0)
    }

    @Test
    fun anActionThatPassesThroughTheGuardAgainAsksOnceAndRunsOnce() {
        val flow = flow()
        showForm(flow)
        rule.runOnIdle { flow.updateAddress("books.example") }
        var asked = 0
        var tab = 0
        var page = 0
        rule.runOnIdle {
            val ask = guard.ask
            guard.ask = { proceed, keep -> asked++; ask!!(proceed, keep) }
            guard.guarded { guard.guarded { tab++ }; page++ }
        }
        assertEquals(1, asked)
        rule.onNodeWithText("Discard").performClick()
        assertEquals(1, asked)
        assertEquals(1, tab)
        assertEquals(1, page)
        assertEquals(0, backs)
    }

    @Test
    fun leavingWhileTheSaveIsWritingNeitherAsksNorCancelsAndTheSourceIsAdded() {
        val commit = CompletableDeferred<Unit>()
        val written = mutableListOf<String>()
        val slow = object : CatalogueAddStore {
            override suspend fun existingAddresses() = emptySet<String>()
            override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String {
                commit.await()
                written += address
                return "source-1"
            }
        }
        val flow = CatalogueAddFlow({ _, _ -> CatalogueValidation.Accepted() }, slow, allowHttp = true, initialAddress = "https://books.example/opds")
        showForm(flow)
        rule.runOnIdle { flow.updateAddress("https://books.example/opds/") }
        rule.runOnIdle { CoroutineScope(Dispatchers.Unconfined).launch { flow.submit() } }
        rule.waitForIdle()
        assertTrue(flow.state.value.saving)

        pressBack()
        var left = 0
        rule.runOnIdle { guard.guarded { left++ } }
        rule.waitForIdle()
        rule.onAllNodesWithText("Discard this catalogue?").assertCountEquals(0)
        assertEquals(0, backs)
        assertEquals(0, left)

        rule.runOnIdle { commit.complete(Unit) }
        rule.waitForIdle()
        assertEquals(listOf("https://books.example/opds/"), written)
        assertEquals(listOf("source-1"), added)
        assertEquals(0, discards)
    }

    @Test
    fun removeAccountDetailsClearsBothFieldsAndClosesThem() {
        val flow = flow()
        showForm(flow)
        rule.onNodeWithText("Add account details (optional)").performClick()
        rule.runOnIdle { flow.updateUsername("reader"); flow.updatePassword("secret") }
        rule.onNodeWithText("Remove account details").performScrollTo().performClick()
        assertEquals("", flow.state.value.username)
        assertEquals("", flow.state.value.password)
        rule.onNodeWithText("Add account details (optional)").assertExists()
        rule.onAllNodesWithText("Remove account details").assertCountEquals(0)
    }

    @Test
    fun aWebdavFormHasNoRemoveAccountDetailsButton() {
        showForm(flow(ServerType.Webdav))
        rule.onAllNodesWithText("Remove account details").assertCountEquals(0)
    }

    @Test
    fun aHeadersSheetWithATypedNameAsksBeforeItCloses() {
        rule.setContent { ParrotTheme(EmberMode.Day) { ServerAccessSection(ServerType.Audiobookshelf, "https://abs.example", emptyList(), null, true, {}, {}) } }
        rule.onNodeWithText("Custom headers").performClick()
        rule.onNode(hasSetTextAction() and hasContentDescription("Header name")).performTextInput("X-Half")
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Discard your changes?").assertExists()
        rule.onNodeWithText("What you typed here isn’t saved.").assertExists()
        rule.onNodeWithText("Keep editing").performClick()
        rule.onNodeWithText("Cancel").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Discard").performClick()
        rule.onAllNodesWithText("Cancel").assertCountEquals(0)
    }

    @Test
    fun anUntouchedHeadersSheetClosesWithoutAsking() {
        rule.setContent { ParrotTheme(EmberMode.Day) { ServerAccessSection(ServerType.Audiobookshelf, "https://abs.example", emptyList(), null, true, {}, {}) } }
        rule.onNodeWithText("Custom headers").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.onAllNodesWithText("Discard your changes?").assertCountEquals(0)
        rule.onAllNodesWithText("Cancel").assertCountEquals(0)
    }

    @Test
    fun editAddressAsksOnlyWhenTheAddressChangedAndASignInSheetNeverAsks() {
        val edit = CatalogueAddFlow({ _, _ -> CatalogueValidation.Accepted() }, NoStore, allowHttp = true, initialAddress = "https://books.example/opds")
        var dismissed = 0
        rule.setContent { ParrotTheme(EmberMode.Day) { CatalogueSettingsEditor(edit, accountOnly = false, name = "Home", onDismiss = { dismissed++ }, requestFocus = false) } }
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, dismissed)
        rule.runOnIdle { edit.updateAddress("https://other.example/opds") }
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Discard your changes?").assertExists()
        assertEquals(1, dismissed)
        rule.onNodeWithText("Discard").performClick()
        assertEquals(2, dismissed)
    }

    @Test
    fun aSignInSheetClosesWithoutAskingEvenWithTypedDetails() {
        val signIn = CatalogueAddFlow({ _, _ -> CatalogueValidation.Accepted() }, NoStore, allowHttp = true, initialAddress = "https://books.example/opds", needsAccount = true)
        var dismissed = 0
        rule.setContent { ParrotTheme(EmberMode.Day) { CatalogueSettingsEditor(signIn, accountOnly = true, name = "Home", onDismiss = { dismissed++ }, requestFocus = false) } }
        rule.runOnIdle { signIn.updateUsername("reader") }
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, dismissed)
        rule.onAllNodesWithText("Discard your changes?").assertCountEquals(0)
    }

    private fun com.retro99.catalogue.ui.add.CatalogueAddViewState.differsFromOpened() = differsFrom(flow(ServerType.Webdav).state.value)

    private object NoStore : CatalogueAddStore {
        override suspend fun existingAddresses() = emptySet<String>()
        override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?) = "added"
    }
}
