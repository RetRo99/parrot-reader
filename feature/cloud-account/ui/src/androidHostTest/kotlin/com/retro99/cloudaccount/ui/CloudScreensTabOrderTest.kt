package com.retro99.cloudaccount.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.cloudaccount.domain.CloudPreparedAudioBook
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-1066: Tab on Parrot Cloud's account and prepared-audio pages reaches Back before the body. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1024dp-h900dp-land-mdpi")
class CloudScreensTabOrderTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the account page's first Tab stop is Back`() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                ProvideWindowWidthClass {
                    androidx.compose.runtime.CompositionLocalProvider(com.retro99.base.ui.compose.LocalCloudBookStorageEnabled provides true) {
                        CloudAccountScreenContent(CloudAccountViewState(
                            authState = CloudAuthState.SignedIn(CloudAccount("u", "reader@example.com")),
                            profileLink = CloudProfileLink("p", "u", syncEnabled = true, autoBackupEnabled = true),
                            isLoading = false,
                        ), TextFieldState(), TextFieldState(), IntentDispatcher {})
                    }
                }
            }
        }
        assertEquals("Back", firstTabStop())
    }

    @Test
    fun `the prepared audio page's first Tab stop is Back`() {
        val crossing = CloudPreparedAudioBook("crossing", "The Crossing", null, 1, 20, true, listOf("c1"), 20)
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                ProvideWindowWidthClass {
                    CloudPreparedAudioContent(CloudPreparedAudioViewState(books = listOf(crossing), isLoading = false), IntentDispatcher {})
                }
            }
        }
        assertEquals("Back", firstTabStop())
    }

    private fun firstTabStop(): String {
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.waitForIdle()
        val config = compose.onNode(isFocused()).fetchSemanticsNode().config
        return (config.getOrNull(SemanticsProperties.ContentDescription) ?: config.getOrNull(SemanticsProperties.Text)?.map { it.text })
            ?.joinToString() ?: "?"
    }
}
