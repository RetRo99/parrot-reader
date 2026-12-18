package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.ui.links.BulkLinkFailure
import com.retro99.books.ui.links.LinkReviewScreenContent
import com.retro99.books.ui.links.LinkReviewViewState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de")
class LinkReviewScreenFailureTest {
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
    fun bulkFailureReasonsUseTheReadersLanguage() {
        compose.setContent {
            ParrotTheme {
                LinkReviewScreenContent(
                    LinkReviewViewState(
                        isLoading = false,
                        linkedCount = 0,
                        bulkFailures = listOf(
                            BulkLinkFailure("Dune", "Dune", CopySource.Library),
                            BulkLinkFailure("Emma", "Emma", null),
                        ),
                    ),
                    IntentDispatcher { },
                )
            }
        }
        compose.onNodeWithText("bereits mit einer anderen Version aus", substring = true).assertExists()
        compose.onNodeWithText("konnte nicht verknüpft werden", substring = true).assertExists()
        compose.onNodeWithText("already the same book", substring = true).assertDoesNotExist()
    }
}
