package com.retro99.books.ui.links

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
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.result.AppError
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-1066: Tab on the Link picker and the Same book review reaches Back before the body. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class LinkScreensTabOrderTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private val failures = mapOf("abs" to AppError.NotFoundError("gone"))

    @Test
    fun `the link picker's first Tab stop is Back`() {
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                ProvideWindowWidthClass {
                    LinkPickerScreenContent(LinkPickerViewState(isLoading = false, catalogueFailures = failures),
                        TextFieldState(), IntentDispatcher {})
                }
            }
        }
        assertEquals("Back", firstTabStop())
    }

    @Test
    fun `the review's first Tab stop is Back`() {
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                ProvideWindowWidthClass {
                    LinkReviewScreenContent(LinkReviewViewState(isLoading = false, catalogueFailures = failures), IntentDispatcher {})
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
