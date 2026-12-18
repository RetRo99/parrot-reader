package com.retro99.catalogue.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.catalogue.ui.add.CatalogueAddFlow
import com.retro99.catalogue.ui.add.CatalogueAddStore
import com.retro99.catalogue.ui.add.CatalogueValidation
import com.retro99.catalogue.ui.sources.CatalogueAddScreenContent
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.ServerType
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Quality bar 2: on a 360 dp phone at font scale 1.3 the WebDAV form's title may wrap to a second line, because on one line German is cut at font scale 1.3 (seen on the Samsung 2026-11-14: "WebDAV-Server hinzu..."). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
class CatalogueAddFormLongLanguagesTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Robolectric measures text with no real font, so a visual-overflow check would prove nothing here; the Samsung shots in the notes show the result. This pins that the title may wrap. */
    private fun titleMaxLines(): Int {
        RuntimeEnvironment.setFontScale(1.3f)
        val flow = CatalogueAddFlow({ _, _ -> CatalogueValidation.Accepted() }, NoStore, allowHttp = true, kind = ServerType.Webdav)
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                val state by flow.state.collectAsState()
                CatalogueAddScreenContent(state, flow, onBack = {}, modifier = Modifier, scope = rememberCoroutineScope(), requestErrorFocus = false)
            }
        }
        val heading = rule.onNode(SemanticsMatcher("is a heading") { it.config.contains(SemanticsProperties.Heading) }).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        heading.config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(results)
        return results.single().layoutInput.maxLines
    }

    @Test @Config(qualifiers = "de-w360dp-h800dp")
    fun germanTitleIsNotCutAtFontScale13() = assertTrue(titleMaxLines() >= 2)

    @Test @Config(qualifiers = "pt-w360dp-h800dp")
    fun portugueseTitleIsNotCutAtFontScale13() = assertTrue(titleMaxLines() >= 2)

    private object NoStore : CatalogueAddStore {
        override suspend fun existingAddresses(): Set<String> = emptySet()
        override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String = "id"
    }
}
