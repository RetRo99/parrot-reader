@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.viewinterop.WebElementView
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.ui.bridge.EpubReaderSettings
import com.retro99.reader.ui.bridge.pageColours
import com.retro99.reader.ui.bridge.readerPreferencesJson
import com.retro99.reader.ui.bridge.spokenStyleJson
import com.retro99.reader.ui.model.toUiModel
import org.w3c.dom.HTMLElement

private fun jsCreate(preferences: String, background: String): HTMLElement =
    js("globalThis.parrotPreview.create(preferences, background)")
private fun jsSet(preferences: String, background: String) { js("globalThis.parrotPreview.set(preferences, background)") }
private fun jsMark(style: String?) { js("globalThis.parrotPreview.mark(style)") }
private fun jsClose() { js("globalThis.parrotPreview.close()") }

/**
 * Web preview: a second Readium web navigator on Android's sample chapter (reader-preview.mjs),
 * given the very preferences and page colour the reader is given, so it reflows as the reader
 * would. Like the reader page it sits under the Compose canvas, which is cleared over it; the
 * canvas keeps every press, so the preview takes none.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun ReaderSettingsPreviewPage(
    settings: ReaderSettingsDomainModel,
    showReadAloudHighlight: Boolean,
    modifier: Modifier,
) {
    // "Match app" follows the app's theme, as in the reader view.
    val appIsDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val reader = remember(settings, appIsDark) { EpubReaderSettings.from(settings.toUiModel(), appDark = appIsDark) }
    val preferences = readerPreferencesJson(reader, appIsDark)
    val background = pageColours(reader, appIsDark).first
    val element = remember { jsCreate(preferences, background) }

    DisposableEffect(element) { onDispose { jsClose() } }
    LaunchedEffect(preferences, background) { jsSet(preferences, background) }
    LaunchedEffect(showReadAloudHighlight, reader) { jsMark(if (showReadAloudHighlight) spokenStyleJson(reader) else null) }

    WebElementView(
        factory = { element },
        modifier = modifier
            .fillMaxSize()
            .drawBehind { drawRect(Color.Transparent, blendMode = BlendMode.Clear) },
    )
}
