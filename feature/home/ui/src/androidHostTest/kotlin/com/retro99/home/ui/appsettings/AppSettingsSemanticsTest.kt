package com.retro99.home.ui.appsettings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.user.api.UserProfile
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** App settings and the profile editor as TalkBack reads them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppSettingsSemanticsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val ann = UserProfile(id = "p1", name = "Ann", createdAt = 0L)
    private val isSelectableGroup = SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)
    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test
    fun settingsScreen() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                AppSettingsScreenContent(
                    viewState = AppSettingsViewState(userProfiles = listOf(ann), activeProfile = ann),
                    onNavigateToReaderSettings = {},
                    onNavigateToDiagnostics = {},
                    intentDispatcher = IntentDispatcher {},
                    buildConfig = TestBuildConfig,
                )
            }
        }
        compose.onNode(hasText("Settings")).assert(isHeading())
        // Theme tiles: radio buttons in one group.
        compose.onNode(hasText("Night") and hasClickAction()).assert(hasRole(Role.RadioButton))
        compose.onNode(isSelectableGroup).assertExists()
        // Add profile reads its name once and is a plain button (no selection state).
        compose.onNode(hasText("Add") and hasClickAction())
            .assert(hasRole(Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
        compose.onAllNodes(hasContentDescription("Add")).assertCountEquals(0)
        // The avatar's initial is not read; long press is labelled.
        compose.onAllNodes(hasText("A")).assertCountEquals(0)
        compose.onNode(hasText("Ann") and hasClickAction()).assert(
            SemanticsMatcher("long click labelled Edit") {
                it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsActions.OnLongClick) { null }?.label == "Edit"
            },
        )
    }

    @Test
    fun compactIphoneLibraryAndSyncOpensSourcesDirectly() {
        var openedSources = false
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Compact) {
                    AppSettingsScreenContent(
                        viewState = AppSettingsViewState(userProfiles = listOf(ann), activeProfile = ann),
                        onNavigateToReaderSettings = {},
                        onNavigateToDiagnostics = {},
                        intentDispatcher = IntentDispatcher {},
                        buildConfig = TestBuildConfig,
                        onNavigateToSources = { openedSources = true },
                        iosPlatform = true,
                    )
                }
            }
        }
        compose.onNode(hasText("Library & sync") and hasClickAction()).performClick()
        compose.runOnIdle { assertTrue(openedSources) }
        compose.onNode(hasText("Hardcover")).assertDoesNotExist()
    }

    @Test
    fun profileEditSheet() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                ProfileEditSheet(
                    profile = ann.copy(avatarId = 1),
                    canDelete = true,
                    showDuplicateNameError = true,
                    showError = false,
                    isBusy = false,
                    onSave = { _, _ -> },
                    onNameChanged = {},
                    onDelete = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNode(hasText("Edit profile")).assert(isHeading())
        compose.onNode(hasSetTextAction())
            .assert(hasContentDescription("Name"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "A profile with this name already exists."))
        compose.onNode(hasContentDescription("Copper")).assert(hasRole(Role.RadioButton)).assertIsNotSelected()
        compose.onNode(hasContentDescription("Moss")).assertIsSelected()
        compose.onNode(isSelectableGroup).assertExists()
    }

    // QA-BUG-0053: the screen's snackbar sits behind the sheet, so a failed save shows in the sheet.
    @Test
    fun profileEditSheetShowsSaveFailure() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                ProfileEditSheet(
                    profile = ann,
                    canDelete = true,
                    showDuplicateNameError = false,
                    showError = true,
                    isBusy = false,
                    onSave = { _, _ -> },
                    onNameChanged = {},
                    onDelete = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNode(hasText("Couldn’t complete that profile action. Try again.")).assertExists()
    }

    private object TestBuildConfig : BuildConfig {
        override val isDebug = false
        override val versionName = "1.0"
        override val versionCode = 1
    }
}
