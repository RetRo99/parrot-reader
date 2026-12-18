package com.retro99.settings.ui.servers

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import com.retro99.base.server.ServerType
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.cloudaccount.domain.CloudPendingChanges
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BulkSignOutPromptTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val cloud = BulkSignOutAccount("Parrot Cloud", ServerType.ParrotCloud, "reader@example.org")
    private val audiobooks = BulkSignOutAccount("Audiobookshelf", ServerType.Audiobookshelf)
    private val checked = BulkCloudPending("cloud")
    private val pending = checked.copy(changes = CloudPendingChanges(
        uploadableByKind = mapOf(CloudPendingChangeKind.READING_POSITIONS to 3),
    ))

    @Test
    fun catalogueLossAppearsOnlyWhenThereIsACatalogueAccount() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CatalogueSignOutEverythingDialog(hasCatalogue = true, onConfirm = {}, onDismiss = {})
            }
        }
        compose.onNode(hasText("their unfinished downloads", substring = true)).assertExists()
        compose.onNode(hasText("Books that are only in Parrot Cloud", substring = true)).assertDoesNotExist()
    }

    @Test
    fun cloudDialogNamesTheAccountsWithoutImplyingPublicCatalogueLoss() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(LocalCloudBookStorageEnabled provides true) {
                    CatalogueSignOutEverythingDialog(
                        hasCatalogue = false, accounts = listOf(cloud, audiobooks), keptIntegrations = listOf("Readwise", "Hardcover"),
                        onConfirm = {}, onDismiss = {},
                    )
                }
            }
        }
        compose.onNode(hasText("Parrot Cloud (reader@example.org) and Audiobookshelf", substring = true)).assertExists()
        compose.onNode(hasText("Readwise and Hardcover stay connected.", substring = true)).assertExists()
        compose.onNode(hasText("Books that are only in Parrot Cloud", substring = true)).assertExists()
        compose.onNode(hasText("their unfinished downloads", substring = true)).assertDoesNotExist()
    }

    @Test
    fun syncOnlyCloudSignOutKeepsTheAccountAndOmitsFileStorageCopy() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(LocalCloudBookStorageEnabled provides false) {
                    CatalogueSignOutEverythingDialog(
                        hasCatalogue = true, accounts = listOf(cloud, audiobooks), pending = pending,
                        onConfirm = {}, onDismiss = {},
                    )
                }
            }
        }
        compose.onNode(hasText("Parrot Cloud (reader@example.org) and Audiobookshelf", substring = true)).assertExists()
        compose.onNode(hasText("their unfinished downloads", substring = true)).assertExists()
        compose.onNode(hasText("What stays:", substring = true)).assertExists()
        compose.onNode(hasText("3 changes haven’t synced yet.")).assertExists()
        compose.onNode(hasText("Books that are only in Parrot Cloud", substring = true)).assertDoesNotExist()
    }

    @Test
    fun aFailedCheckBlocksSignOutAndRetryChecksAgain() {
        var checks = 0
        var confirmed = 0
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                BulkSignOutPrompt(
                    readCloudChanges = { if (++checks == 1) error("unavailable"); checked },
                    syncCloudChanges = { it },
                    accounts = listOf(cloud), hasCatalogue = false, keptIntegrations = emptyList(),
                    onConfirm = { confirmed++ }, onDismiss = {},
                )
            }
        }
        button("Sign out").assertIsNotEnabled()
        compose.onNode(hasText("Couldn’t check whether all changes have synced.")).assertExists()
        button("Cancel").assertIsEnabled()
        button("Try again").performClick()
        compose.onNode(hasText("Everything is synced.")).assertExists()
        button("Sign out").performClick()
        compose.runOnIdle { assertEquals(1, confirmed) }
    }

    @Test
    fun newUnsentChangesInterruptConfirmation() {
        var checks = 0
        var confirmed = 0
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                BulkSignOutPrompt(
                    readCloudChanges = { if (++checks == 1) checked else pending },
                    syncCloudChanges = { checked },
                    accounts = listOf(cloud), hasCatalogue = false, keptIntegrations = emptyList(),
                    onConfirm = { confirmed++ }, onDismiss = {},
                )
            }
        }
        button("Sign out").performClick()
        compose.onNode(hasText("3 changes haven’t synced yet.")).assertExists()
        compose.runOnIdle { assertEquals(0, confirmed) }
        button("Sync first").performClick()
        compose.onNode(hasText("Everything is synced.")).assertExists()
    }

    private fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())
}
