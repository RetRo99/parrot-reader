package com.retro99.login.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.semantics.Role
import com.retro99.base.server.ServerType
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.login.ui.login.AddressCheck
import com.retro99.login.ui.login.LoginFieldError
import com.retro99.login.ui.login.LoginScreenContent
import com.retro99.login.ui.login.LoginViewState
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

/** What TalkBack gets from the server sign-in form: field names, errors, progress, order. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class LoginAccessibilityTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private fun show(state: LoginViewState, password: String = "") = compose.setContent {
        ParrotTheme(EmberMode.Night) {
            ProvideWindowWidthClass {
                LoginScreenContent(
                    urlState = TextFieldState(),
                    usernameState = TextFieldState(),
                    passwordState = TextFieldState(password),
                    viewState = state,
                    isExistingServerLogin = false,
                    intentDispatcher = IntentDispatcher {},
                    onBackClick = {},
                    onCatalogueAddSelected = {},
                )
            }
        }
    }

    @Test
    fun fieldsAreNamedAndPasswordIsAPassword() {
        show(LoginViewState())
        listOf("Server address", "Username", "Password").forEach {
            compose.onNode(hasContentDescription(it) and hasSetTextAction()).assertExists()
        }
        compose.onNode(hasContentDescription("Password") and hasSetTextAction())
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        compose.onNodeWithText("Connect a server").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    // uiautomator and screen readers read the node's text: a typed password must not be in it.
    @Test
    fun typedPasswordIsNotInTheAccessibilityNode() {
        show(LoginViewState(), password = "hunter2")
        val config = compose.onNode(hasContentDescription("Password") and hasSetTextAction()).fetchSemanticsNode().config
        val exposed = listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text) +
            (config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList())
        assertFalse(exposed.toString(), exposed.any { "hunter2" in it })
    }

    @Test
    fun errorIsOnTheFieldAndAnnounced() {
        show(LoginViewState(usernameError = LoginFieldError.Required))
        compose.onNode(hasContentDescription("Username") and hasSetTextAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Username is required"))
        compose.onNodeWithText("Username is required").assert(polite)
    }

    @Test
    fun aDetectedHttpServerHasSeparateDiscoveryAndEncryptionMessages() {
        show(LoginViewState(
            selectedServerType = ServerType.Audiobookshelf,
            addressCheck = AddressCheck.Found(
                serverType = ServerType.Audiobookshelf,
                host = "books.example.com",
                switched = false,
                supportsBrowserSignIn = false,
                isInsecure = true,
            ),
        ))
        compose.onNodeWithText("✓ Found Audiobookshelf at books.example.com").assertExists()
        compose.onNodeWithText("This connection is not encrypted.").assertExists()
    }

    @Test
    fun signingInIsAnnounced() {
        show(LoginViewState(isLoading = true))
        compose.onNodeWithText("Signing in…").assert(polite)
    }

    @Test
    fun connectTitleSitsInTheSameHeaderAsBack() {
        show(LoginViewState())
        val title = compose.onNodeWithText("Connect a server").getBoundsInRoot()
        val back = compose.onNodeWithContentDescription("Back").getBoundsInRoot()
        assertTrue("title at ${title.top} lies below Back at ${back.bottom}", title.top < back.bottom)
        assertTrue("title lies beside Back", title.left >= back.right)
    }

    @Test
    fun backIsReadFirst() {
        show(LoginViewState())
        compose.onNodeWithContentDescription("Back")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.TraversalIndex, -1f))
    }

    // The add form shows one Server type dropdown, no https promise (QA-BUG-2368).
    @Test
    fun newFormHasOneServerTypeDropdownAndNoHttpsPromise() {
        show(LoginViewState())
        compose.onNodeWithText("Server type", ignoreCase = true).assertExists()
        assertTrue(compose.onAllNodes(isSelectable()).fetchSemanticsNodes().isEmpty())
        assertFalse(compose.onAllNodes(hasText("https:// is added for you", substring = true)).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("Parrot tries", substring = true).assertExists()
    }

    private fun assertCredentialFields(type: ServerType, shown: Boolean) {
        show(LoginViewState(selectedServerType = type))
        for (name in listOf("Username", "Password")) {
            val nodes = compose.onAllNodes(hasContentDescription(name) and hasSetTextAction()).fetchSemanticsNodes()
            assertTrue("$type $name shown=$shown", nodes.isNotEmpty() == shown)
        }
    }

    @Test fun dropboxLoginHidesUsernameAndPassword() = assertCredentialFields(ServerType.Dropbox, shown = false)

    @Test fun opdsLoginHidesUsernameAndPassword() = assertCredentialFields(ServerType.Opds, shown = false)

    @Test fun storytellerLoginShowsUsernameAndPassword() = assertCredentialFields(ServerType.Storyteller, shown = true)

    @Test fun audiobookshelfLoginShowsUsernameAndPassword() = assertCredentialFields(ServerType.Audiobookshelf, shown = true)

    @Test
    fun theServerTypeLabelNamesTheDropdown() {
        show(LoginViewState(selectedServerType = ServerType.Audiobookshelf))
        compose.onNode(hasContentDescription("Server type") and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Audiobookshelf"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList))
    }

    @Test
    fun aDisabledSignInSaysWhatIsMissing() {
        show(LoginViewState())
        compose.onNodeWithText("Enter the server address to sign in.").assertExists()
    }

    // On the web a control inside a text field leaves the browser's focus in the field's input.
    @Test
    fun passwordEyeIsNotInsideThePasswordField() {
        show(LoginViewState())
        compose.onNodeWithContentDescription("Show password").assert(hasAnyAncestor(hasSetTextAction()).not())
    }

    // The form scrolls below Back, so the title never slides under it (Servers report P2).
    @Test
    @Config(qualifiers = "w411dp-h480dp-port-xxhdpi")
    fun formScrollsBelowBack() {
        show(LoginViewState())
        val back = compose.onNodeWithContentDescription("Back").getBoundsInRoot()
        val form = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("Server type", ignoreCase = true))).getBoundsInRoot()
        assertTrue("form top ${form.top} above Back's bottom ${back.bottom}", form.top >= back.bottom)
    }
}
