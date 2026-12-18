package com.retro99.catalogue.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import com.retro99.base.server.ServerType
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.catalogue.ui.add.CatalogueAddFlow
import com.retro99.catalogue.ui.add.CatalogueAddStore
import com.retro99.catalogue.ui.add.CatalogueValidation
import com.retro99.catalogue.ui.sources.CatalogueAddScreenContent
import com.retro99.server.api.OpdsAccountDetails
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The add-a-catalogue form: an address first, account details when needed, Enter adds the address. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogueAddLibraryFormTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val checked = mutableListOf<String>()
    private val flow = CatalogueAddFlow({ address, _ -> checked += address; CatalogueValidation.Accepted() }, NoStore, allowHttp = true)

    private fun show(addFlow: CatalogueAddFlow = flow) = rule.setContent {
        ParrotTheme(EmberMode.Day) { Form(addFlow) }
    }

    @Composable
    private fun Form(flow: CatalogueAddFlow) {
        val state by flow.state.collectAsState()
        CatalogueAddScreenContent(state, flow, onBack = {}, modifier = Modifier, scope = rememberCoroutineScope(), requestErrorFocus = false)
    }

    @Test
    fun theFormAsksForAnAddressAndHasNoTypeChoice() {
        show()
        rule.onNodeWithText("Add a catalogue").assertExists()
        rule.onNodeWithText("The OPDS address, often ending in /opds. Without https://, Parrot adds it.").assertExists()
        listOf("Storyteller", "Audiobookshelf", "What are you connecting?", "Needs an account").forEach {
            rule.onAllNodesWithText(it).assertCountEquals(0)
        }
    }

    @Test
    fun accountDetailsStartClosedAndOpenFromTheOptionalButton() {
        show()
        rule.onAllNodesWithContentDescription("Username").assertCountEquals(0)
        rule.onNodeWithText("Add account details (optional)").performClick()
        rule.onNodeWithContentDescription("Username").assertExists()
        rule.onAllNodesWithText("Add account details (optional)").assertCountEquals(0)
    }

    @Test
    fun aCatalogueThatAsksForSignInOpensTheAccountFieldsWithANote() {
        val addFlow = CatalogueAddFlow({ _, _ -> CatalogueValidation.NeedsBasic }, NoStore, allowHttp = true, initialAddress = "https://books.example/opds")
        show(addFlow)
        rule.onNodeWithContentDescription("Catalogue address").performImeAction()
        rule.waitForIdle()
        rule.onNodeWithText("This catalogue asks for an account.").assertExists()
        rule.onNodeWithContentDescription("Username").assertExists()
        rule.onNodeWithContentDescription("Catalogue address").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
    }

    @Test
    fun addIsOffUntilThereIsAnAddressAndSaysWhy() {
        show()
        rule.onNodeWithText("Enter the catalogue’s address.").assertExists()
        rule.onNodeWithText("Add catalogue").assertIsNotEnabled()
        flow.updateAddress("x")
        rule.onAllNodesWithText("Enter the catalogue’s address.").assertCountEquals(0)
        rule.onNodeWithText("Add catalogue").assertIsEnabled()
    }

    @Test
    fun aFormatErrorShowsOnAddAndNotWhileTyping() {
        show()
        flow.updateAddress("ftp://books.example")
        val message = "Start with http:// or https://, or leave it out."
        rule.onAllNodesWithText(message).assertCountEquals(0)
        rule.onNodeWithText("Add catalogue").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(message).assertCountEquals(1)
        assertEquals(emptyList(), checked)
    }

    @Test
    fun enterInTheAddressAddsIt() {
        show()
        flow.updateAddress("https://books.example/opds")
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.waitForIdle()
        assertEquals(listOf("https://books.example/opds"), checked.map { it.removeSuffix("/") })
    }

    @Test
    fun opdsCredentialRejectionIsOnlyShownUnderThePassword() {
        assertCredentialErrorPlacement(ServerType.Opds, "Catalogue address")
    }

    @Test
    fun webdavCredentialRejectionIsOnlyShownUnderThePassword() {
        assertCredentialErrorPlacement(ServerType.Webdav, "Server address")
    }

    @Test
    fun connectionFailureIsShownUnderTheAddress() {
        val addFlow = CatalogueAddFlow(
            { _, _ -> CatalogueValidation.Unreachable },
            NoStore,
            allowHttp = true,
            initialAddress = "https://books.example/opds",
            needsAccount = true,
        )
        show(addFlow)
        val address = rule.onNodeWithContentDescription("Catalogue address")
        address.performImeAction()
        val message = "Can't reach this address. Check it for typos, and that the catalogue is running and on the same network."
        address.assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, message))
        rule.onAllNodesWithText(message).assertCountEquals(1)
    }

    private fun assertCredentialErrorPlacement(kind: ServerType, addressLabel: String) {
        val addFlow = CatalogueAddFlow(
            { _, _ -> CatalogueValidation.InvalidCredentials },
            NoStore,
            allowHttp = true,
            initialAddress = "https://books.example/catalogue",
            needsAccount = true,
            kind = kind,
        )
        show(addFlow)
        val address = rule.onNodeWithContentDescription(addressLabel)
        address.performImeAction()
        rule.onAllNodesWithText("Username or password is incorrect.").assertCountEquals(1)
        address.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
    }

    private object NoStore : CatalogueAddStore {
        override suspend fun existingAddresses(): Set<String> = emptySet()
        override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String = "id"
    }
}
