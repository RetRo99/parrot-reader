package com.retro99.cloudaccount.ui

import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.cloudaccount.domain.CloudStorageUsage
import com.retro99.cloudaccount.domain.CloudAccountException
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.sync.domain.SyncPhase
import com.retro99.sync.domain.SyncStatus
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What TalkBack gets from Parrot Cloud: named fields, announced errors and progress, roles and states. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class CloudAccountAccessibilityTest {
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
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun show(state: CloudAccountViewState, password: String = "") = compose.setContent {
        ParrotTheme(EmberMode.Night) {
            ProvideWindowWidthClass {
                androidx.compose.runtime.CompositionLocalProvider(com.retro99.base.ui.compose.LocalCloudBookStorageEnabled provides true) { CloudAccountScreenContent(state, TextFieldState(), TextFieldState(password), IntentDispatcher {}) }
            }
        }
    }

    private val create = CloudAccountViewState(authState = CloudAuthState.SignedOut, mode = CloudAccountMode.CreateAccount, isLoading = false)

    @Test
    fun cloudUsesTheSameTitleInsetAsOtherSettingsPages() {
        show(create)
        assertEquals(76.dp, compose.onNodeWithText("Parrot Cloud").getBoundsInRoot().left)
    }

    @Test
    fun createAccountFormIsNamedAndTheTermsBoxIsACheckbox() {
        show(create)
        compose.onNodeWithText("Parrot Cloud").assert(heading)
        compose.onNode(hasContentDescription("Email") and hasSetTextAction()).assertExists()
        compose.onNode(hasContentDescription("Password") and hasSetTextAction())
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        compose.onNode(hasText("I agree to the Terms of Service", substring = true))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        // The decorative ticks are not read out.
        compose.onNodeWithText("✓").assertDoesNotExist()
    }

    // uiautomator and screen readers read the node's text: a typed password must not be in it.
    @Test
    fun typedPasswordIsNotInTheAccessibilityNode() {
        show(create, password = "hunter2")
        val config = compose.onNode(hasContentDescription("Password") and hasSetTextAction()).fetchSemanticsNode().config
        val exposed = listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text) +
            (config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList())
        org.junit.Assert.assertFalse(exposed.toString(), exposed.any { "hunter2" in it })
    }

    // The new-password form (reset link): both fields are secure fields too.
    @Test
    fun typedNewPasswordIsNotInTheAccessibilityNode() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) { ProvideWindowWidthClass { SetNewPasswordScreen(expired = false, email = "a@b.c", onSave = {}, onRequestReset = {}, onOpenParrot = {}, onDone = {}) } }
        }
        val fields = compose.onAllNodes(hasSetTextAction())
        val count = fields.fetchSemanticsNodes().size
        org.junit.Assert.assertEquals(2, count)
        repeat(count) { fields[it].performTextInput("hunter2") }
        repeat(count) {
            val config = fields[it].fetchSemanticsNode().config
            org.junit.Assert.assertTrue(config.contains(SemanticsProperties.Password))
            val exposed = listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text) +
                (config.getOrNull(SemanticsProperties.Text)?.map { t -> t.text } ?: emptyList())
            org.junit.Assert.assertFalse(exposed.toString(), exposed.any { t -> "hunter2" in t })
        }
    }

    @Test
    fun anArrivingExpiredLinkOffersAReplacement() {
        var requestedEmail: String? = null
        showNewPassword(expired = true, onRequestReset = { requestedEmail = it })
        compose.onNodeWithText("Request a new reset link").performClick()
        compose.onNodeWithText("Reset your password").assertExists()
        compose.onNodeWithText("Send link").performClick()
        compose.onNodeWithText("If that address has an account, a reset link is on its way.").assertExists()
        assertEquals("reader@example.org", requestedEmail)
    }

    @Test
    fun expiredLinkCanBeLeftAfterDismissingTheResetRequest() {
        var openedParrot = false
        showNewPassword(expired = true, onOpenParrot = { openedParrot = true })
        compose.onNodeWithText("Request a new reset link").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Reset your password").assertDoesNotExist()
        compose.onNodeWithText("Open Parrot").performClick()
        compose.runOnIdle { assertEquals(true, openedParrot) }
    }

    @Test
    fun expiryAfterSaveRetiresThePasswordFormAndOffersAReplacement() {
        showNewPassword(expired = false, onSave = { throw CloudAccountException.RecoveryLinkExpired() })
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("test-password")
        fields[1].performTextInput("test-password")
        compose.onNodeWithText("Save password").performClick()
        compose.onNodeWithText("Request a new reset link").assertExists()
        compose.onNodeWithText("Save password").assertDoesNotExist()
        compose.onNodeWithText("Open Parrot").performClick()
    }

    private fun showNewPassword(
        expired: Boolean,
        onSave: suspend (String) -> Unit = {},
        onRequestReset: suspend (String) -> Unit = {},
        onOpenParrot: () -> Unit = {},
    ) = compose.setContent {
        ParrotTheme(EmberMode.Night) {
            ProvideWindowWidthClass {
                SetNewPasswordScreen(
                    expired = expired,
                    email = "reader@example.org",
                    onSave = onSave,
                    onRequestReset = onRequestReset,
                    onOpenParrot = onOpenParrot,
                    onDone = {},
                )
            }
        }
    }

    @Test
    fun passwordErrorIsOnTheFieldAndAnnounced() {
        show(create.copy(error = CloudAccountError.WeakPassword))
        val message = "Choose a stronger password and try again."
        compose.onNode(hasContentDescription("Password") and hasSetTextAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, message))
        compose.onNodeWithText(message).assert(polite)
    }

    @Test
    fun creatingTheAccountIsAnnounced() {
        show(create.copy(isLoading = true))
        compose.onNodeWithText("Creating account…").assert(polite)
    }

    @Test
    fun signedInExposesStorageProgressAndTheBackupSwitch() {
        show(
            CloudAccountViewState(
                authState = CloudAuthState.SignedIn(CloudAccount("u", "reader@example.com")),
                profileLink = CloudProfileLink("p", "u", syncEnabled = true, autoBackupEnabled = true),
                isLoading = false,
                storageUsage = CloudStorageUsage(usedBytes = 1_000_000_000, reservedBytes = 0, quotaBytes = 4_000_000_000, availableBytes = 3_000_000_000),
            ),
        )
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0.25f, 0f..1f)))
            .assertExists()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        // The sync status line changes in place (syncing, synced, failed).
        compose.onNode(polite).assertExists()
    }

    @Test
    fun aLongPullShowsTheChangesReceivedSoFar() {
        // A first sync reads the account's whole history before it sends anything; the count moves meanwhile.
        show(
            CloudAccountViewState(
                authState = CloudAuthState.SignedIn(CloudAccount("u", "reader@example.com")),
                profileLink = CloudProfileLink("p", "u", syncEnabled = true, autoBackupEnabled = false),
                isLoading = false,
                syncStatus = SyncStatus.Running(SyncPhase.APPLYING, completedItems = 150),
            ),
        )
        compose.onNodeWithText("150 changes received").assertExists()
    }
}
