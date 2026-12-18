@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.base.ui.translate

import kotlin.js.JsAny
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class BrowserSentenceTranslatorTest {
    @Test
    fun settingsListsEitherAvailableEnglishDirection() = withBrowserTranslator("en>de,sl>en") { translator ->
        assertEquals(setOf("de", "sl"), translator.downloaded())
        assertEquals(emptyList(), translator.missingModels("en-US", "de-DE"))
        assertEquals(listOf("de"), translator.missingModels("de-DE", "en-US"))
        assertEquals(listOf("sl"), translator.missingModels("en", "sl"))
        assertEquals(emptyList(), translator.missingModels("sl", "en"))
    }

    @Test
    fun settingsListsLanguagesFromAnAvailableDirectPair() = withBrowserTranslator("fr>es") { translator ->
        assertEquals(emptyList(), translator.missingModels("fr", "es"))
        assertEquals(setOf("fr", "es"), translator.downloaded())
        assertEquals(listOf("fr"), translator.missingModels("es", "fr"))
    }

    private fun withBrowserTranslator(availablePairs: String, test: suspend (BrowserSentenceTranslator) -> Unit) =
        runTest {
            val previous = installBrowserTranslator(availablePairs)
            try {
                test(BrowserSentenceTranslator())
            } finally {
                restoreShell(previous)
            }
        }
}

private fun installBrowserTranslator(availablePairs: String): JsAny? = js(
    """(() => {
        const previous = globalThis.parrotShell;
        const available = new Set(availablePairs.split(","));
        globalThis.parrotShell = { translator: {
            available: () => true,
            state: async (from, to) => available.has(from + ">" + to) ? "available" : "downloadable",
            download: () => { throw new Error("Settings must not download a model"); },
        } };
        return previous ?? null;
    })()""",
)

private fun restoreShell(previous: JsAny?): Unit = js("globalThis.parrotShell = previous")
