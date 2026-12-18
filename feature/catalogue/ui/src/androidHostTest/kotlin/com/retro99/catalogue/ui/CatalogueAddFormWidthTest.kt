package com.retro99.catalogue.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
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
import kotlin.test.assertTrue

/** QA-BUG-0648: on a wide window the add form's fields stay in a form-width column, not edge to edge. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class CatalogueAddFormWidthTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val flow = CatalogueAddFlow({ _, _ -> CatalogueValidation.Accepted() }, NoStore, allowHttp = true)

    @Test
    fun `the address field is at most 560 dp wide in a 1000 dp window`() {
        rule.setContent {
            CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                ParrotTheme(EmberMode.Day) {
                    val state by flow.state.collectAsState()
                    CatalogueAddScreenContent(state, flow, onBack = {}, modifier = Modifier.width(1000.dp), scope = rememberCoroutineScope(), requestErrorFocus = false)
                }
            }
        }
        val field = rule.onAllNodes(hasSetTextAction())[0].getBoundsInRoot()
        val width = field.right - field.left
        assertTrue(width <= 560.dp, "address field is $width wide")
    }

    private object NoStore : CatalogueAddStore {
        override suspend fun existingAddresses(): Set<String> = emptySet()
        override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String = "id"
    }
}
