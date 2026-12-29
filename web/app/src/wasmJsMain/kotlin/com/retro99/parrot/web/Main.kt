@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.parrot.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.window.ComposeViewport
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.map.Mapper
import com.github.michaelbull.result.getOrElse
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.AppInitializer
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.books.domain.FileImportManager
import com.retro99.cloudaccount.domain.CloudPasswordResetRepository
import com.retro99.cloudaccount.domain.CloudSignUpStatus
import com.retro99.cloudaccount.domain.usecase.SignInCloudAccountUseCase
import com.retro99.cloudaccount.ui.SetNewPasswordScreen
import com.retro99.base.ui.compose.PageAddress
import androidx.compose.foundation.isSystemInDarkTheme
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.database.implementation.initBrowserDatabase
import com.retro99.home.ui.navigation.LocalHomeFrame
import com.retro99.parrot.App
import com.retro99.parrot.di.initKoin
import com.retro99.parrot.initializer.CoilInitializer
import com.retro99.parrot.web.library.FrontPageGate
import com.retro99.reader.ui.bridge.EpubReaderBridgeRegistry
import com.retro99.reader.ui.bridge.WebEpubReaderBridge
import com.retro99.translations.StringRes
import io.github.vinceglb.filekit.BrowserFile
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.WebFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.promise
import okio.Buffer
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.LocalResourceReader
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import resources.translations.cloud_account_tos_checkbox
import resources.translations.cloud_account_tos_checkbox_sync_only
import resources.translations.general_close
import resources.translations.parrot_cloud_signup_closed
import resources.translations.web_google_sign_in_incomplete
import resources.translations.web_sealed_save_failed
import resources.translations.web_server_notice_connector_denied
import resources.translations.web_server_notice_connector_unreachable
import resources.translations.web_server_notice_get_connector
import resources.translations.web_server_notice_get_connector_link
import resources.translations.web_server_notice_unreachable
import resources.translations.web_tab_moved
import resources.translations.web_tab_one_at_a_time
import resources.translations.web_tab_open_elsewhere
import resources.translations.web_tab_use_here
import resources.translations.web_tab_waiting
import kotlin.js.Promise
import kotlin.time.measureTimedValue

// Spike aid: the paths given as `?import=<path>`, one per line.
// The app's wasm linear memory, for web/tools/dictionary-memory-check.mjs: it never shrinks, so its size shows what passed through it.
private fun jsKeepWasmMemory(memory: JsAny) { js("globalThis.parrotWasmMemory = memory") }
private fun jsMobiCheckPath(): String? = js("""globalThis.parrotRelease === true ? null : new URLSearchParams(globalThis.location.search).get("mobi-check")""")

private fun jsImportPaths(): String = js("""new URLSearchParams(globalThis.location.search).getAll("import").join("\n")""")
private fun jsImportTogether(): Boolean = js("new URLSearchParams(globalThis.location.search).has('together')")
private fun jsFetchFile(path: String): Promise<BrowserFile> = js(
    """fetch(path).then((r) => r.ok ? r.blob() : Promise.reject(new Error(path + " not found (" + r.status + ")")))
        .then((blob) => new File([blob], path.split("/").pop()))""",
)

// Two tabs would each hold their own copy of the database and save over each other, so the app
// runs under a lock that is held until the tab goes away. Answers whether this tab got it within
// `waitMs` (forever when negative). At start it waits three seconds: a tab that left for
// "Continue with Google" and came straight back found its own earlier page still holding it.
private fun jsTakeLock(waitMs: Int): Promise<JsBoolean> = js(
    """new Promise((resolve) => {
        const giveUp = new AbortController();
        const timer = waitMs < 0 ? 0 : setTimeout(() => giveUp.abort(), waitMs);
        navigator.locks.request("parrot-app", { signal: giveUp.signal }, () => {
            clearTimeout(timer);
            resolve(true);
            return new Promise(() => {});
        }).catch(() => resolve(false));
    })""",
)

// A second tab is not refused: it offers "Use Parrot here" (B4 (a), docs/web-look-like-web-report.txt).
// The tab holding the app is asked over a BroadcastChannel and steps back by reloading: its usual
// close path runs (pagehide: the database journal to localStorage, the closing reading-place push,
// the kept screen), the lock goes with the old page, and the reloaded page shows "moved" instead of
// asking for the lock. The asking tab starts only once it holds the lock, so two tabs never write
// the database at once, and it reads what the other left the way a reopened tab does. IndexedDB
// runs the old page's write transactions before any the new holder begins.
// shortcut: work in flight in the tab stepping back (an import, a download) stops as on closing the
// tab; make it wait for them if that is ever missed.
private fun jsStepBackWhenAsked() {
    js(
        """(globalThis.parrotTabs ||= new BroadcastChannel("parrot-tabs")).onmessage = (e) => {
            if (e.data !== "take-over") return;
            try { sessionStorage.setItem("parrot-moved", "1"); } catch (_) {}
            location.reload();
        }""",
    )
}
private fun jsAskForApp() { js("""(globalThis.parrotTabs ||= new BroadcastChannel("parrot-tabs")).postMessage("take-over")""") }
// This page is the reload of a tab that stepped back (answered once; a later reload asks for the lock).
private fun jsMovedHere(): Boolean = js(
    """(() => { try { const moved = sessionStorage.getItem("parrot-moved") === "1"; sessionStorage.removeItem("parrot-moved"); return moved; } catch (_) { return false; } })()""",
)
// The tab page (design/BOOKFUSION_FEATURES_2_DESIGN.md, "Web second tab"): plain HTML and CSS with
// Ember tokens, because it shows before the app draws. Night unless the browser asks for light.
private const val TAB_PAGE_CSS = """
.tab{--bg:#16110D;--h:#F2E8DA;--t:#B3A594;--fill:#D98A4E;--ink:#1C0F05;--w:500;box-sizing:border-box;min-height:100%;overflow:auto;background:var(--bg);display:flex;align-items:center;justify-content:center;padding:24px 20px;text-align:left}
@media (prefers-color-scheme:light){.tab{--bg:#F7F1E8;--h:#221A13;--t:#5E5145;--fill:#A9561F;--ink:#FFFFFF;--w:600}}
.tab main{width:100%;max-width:560px;display:flex;flex-direction:column;align-items:stretch;gap:16px}
.tab img{width:64px;height:64px;border-radius:14px;align-self:flex-start}
.tab h1{margin:8px 0 0;font:var(--w) 28px/34px Georgia,serif;color:var(--h)}
.tab p{margin:0;font:15px/22px system-ui,sans-serif;color:var(--t)}
.tab button{margin-top:8px;min-height:52px;min-width:200px;padding:0 28px;border:0;border-radius:26px;background:var(--fill);color:var(--ink);font:700 15px system-ui,sans-serif;cursor:pointer}
.tab button:hover{background-image:linear-gradient(color-mix(in srgb,var(--ink) 8%,transparent),color-mix(in srgb,var(--ink) 8%,transparent))}
.tab :focus-visible{outline:2px solid var(--fill);outline-offset:2px}
.tab h1:focus{outline:none}
@media (min-width:600px){.tab{text-align:center}.tab main{align-items:center}.tab img{align-self:center}.tab button{width:auto}}
"""
// Heading, a status line and one button; resolves on the press, after showing `waiting` and moving focus to the heading.
private fun jsShowTurn(css: String, text: String, one: String, button: String, waiting: String): Promise<JsAny?> = js(
    """new Promise((resolve) => {
        const root = document.getElementById("root");
        root.innerHTML = '<style></style><div class="tab"><main><img src="icons/icon-192.png" alt=""><h1 tabindex="-1"></h1><p role="status"></p><button type="button"></button></main></div>';
        root.querySelector("style").textContent = css;
        document.documentElement.lang = navigator.language || "en";
        const head = root.querySelector("h1"), words = root.querySelector("p"), press = root.querySelector("button");
        head.textContent = text;
        words.textContent = one;
        press.textContent = button;
        press.onclick = () => { words.textContent = waiting; press.remove(); head.focus(); resolve(null); };
        press.focus();
        dispatchEvent(new Event("parrot-first-frame"));
    })""",
)
private fun jsClearRoot() { js("document.getElementById('root').replaceChildren()") }
private suspend fun wordOr(res: StringResource, english: String) = try { getString(res) } catch (e: Throwable) { english }

// Holds the app lock when it returns true; false when Web Locks fail (the old refusal is shown).
private suspend fun takeTurn(): Boolean {
    val moved = jsMovedHere()
    if (!moved && jsTakeLock(3000).await<JsBoolean>().toBoolean()) return true
    jsShowTurn(
        TAB_PAGE_CSS,
        if (moved) wordOr(StringRes.web_tab_moved, "Parrot moved to another tab.")
        else wordOr(StringRes.web_tab_open_elsewhere, "Parrot is open in another tab."),
        wordOr(StringRes.web_tab_one_at_a_time, "Parrot runs in one tab at a time."),
        wordOr(StringRes.web_tab_use_here, "Use Parrot here"),
        wordOr(StringRes.web_tab_waiting, "Opening Parrot here. If nothing happens, close the other Parrot tab."),
    ).await<JsAny?>()
    jsAskForApp()
    if (!jsTakeLock(-1).await<JsBoolean>().toBoolean()) return false
    jsClearRoot()
    return true
}
private fun jsShowMessage(css: String, text: String) {
    js("(document.getElementById('root').innerHTML = '<style></style><div class=\"tab\"><main><img src=\"icons/icon-192.png\" alt=\"\"><h1></h1></main></div>', document.querySelector('#root style').textContent = css, document.querySelector('#root h1').textContent = text, dispatchEvent(new Event('parrot-first-frame')))")
}
// Spike aid: `?reset` starts clean. The saved databases are removed by initBrowserDatabase.
private fun jsResetAsked(): Boolean = js("new URLSearchParams(globalThis.location.search).has('reset')")
private fun jsClearBooksAndSettings(): Promise<JsAny?> = js(
    """(globalThis.parrotSealedSettings.current.storage.clear(), caches.keys().then((names) =>
        Promise.all(names.filter((name) => name.startsWith("parrot-book-") || name === "parrot-fonts").map((name) => caches.delete(name)))))""",
)
private fun jsSettingsReady(): Promise<JsAny?> = js("globalThis.parrotSealedSettings.open().then((store) => { globalThis.parrotSealedSettings.current = store; })")
private fun jsBooksReady(): Promise<JsAny?> = js("globalThis.parrotBooks.ready")
// The import (book-import.mjs) reads an EPUB's manifest from lib/epub, as the phones' Readium would.
private fun jsSetDescribeEpub(describe: (String) -> Promise<JsAny?>) { js("globalThis.parrotBooks.describeEpub = describe") }

// Dropbox's return page (dropbox-callback.html) opens in a tab of its own and hands its address over
// this channel; the sign-in waiting here (DropboxOAuthCallbackRegistry) checks the address and state.
private fun jsListenForDropboxReturn(onReturn: (String) -> Unit) {
    js("""new BroadcastChannel("parrot-dropbox").onmessage = (e) => { if (typeof e.data === "string") onReturn(e.data); }""")
}

private fun jsBooksAddress(): String = js("location.origin + '/books/'")
private fun jsBookFile(address: String): Promise<JsAny> = js(
    """globalThis.parrotBooks.fetch(address)
        .then((r) => r.ok ? r.arrayBuffer() : Promise.reject(new Error(address + " not found (" + r.status + ")")))
        .then((buffer) => new Int8Array(buffer))""",
)
private fun jsLength(bytes: JsAny): Int = js("bytes.length")
private fun jsByteAt(bytes: JsAny, index: Int): Byte = js("bytes[index]")

// A stored cover is an address under /books/, which only the book's cache answers (book-files.mjs),
// so it must not go to the network fetcher.
private val bookCoverFetcher = Fetcher.Factory<Uri> { data, options, _ ->
    val address = data.toString()
    if (!address.startsWith(jsBooksAddress())) return@Factory null
    Fetcher {
        val bytes = jsBookFile(address).await<JsAny>()
        // shortcut: one call into JavaScript per byte, unnoticed for a cover (230 KB); copy in one
        // piece if anything larger ever comes this way.
        val copy = ByteArray(jsLength(bytes)) { jsByteAt(bytes, it) }
        SourceFetchResult(ImageSource(Buffer().write(copy), options.fileSystem), null, DataSource.DISK)
    }
}

// Shared code hands a stored cover to the image loader as "file://<path>" (LocalBooksRepository).
// On web that path is an address under /books/, so the loader is built again with the prefix taken
// off first and a fetcher that reads such an address from the book's cache.
private fun loadWebCovers(shared: CoilInitializer) = SingletonImageLoader.setUnsafe { context ->
    ImageLoader.Builder(context)
        .components {
            add(Mapper<String, String> { data, _ -> data.takeIf { it.startsWith("file://http") }?.removePrefix("file://") })
            add(bookCoverFetcher)
            shared.addComponents(this)
        }
        .build()
}

// In a browser a string is loaded after the first frame that asks for it, and is empty until then.
// The account screen's terms line (cloudTermsAcceptanceText, shared) refuses an empty text, which
// stopped the whole app from drawing. A string loaded once is there at once the next time.
private suspend fun loadEarlyStrings() {
    getString(StringRes.cloud_account_tos_checkbox)
    getString(StringRes.cloud_account_tos_checkbox_sync_only)
}

// The unreachable-server notice is drawn by the page, not by Compose, so it gets its words here.
private fun jsNoticeTexts(unreachable: String, getConnector: String, denied: String, approved: String, link: String, close: String, googleFailed: String, signUpClosed: String, saveFailed: String): JsAny =
    js("({ unreachable, getConnector, denied, approved, link, close, googleFailed, signUpClosed, saveFailed })")
private fun jsNoTexts(): JsAny = js("({})")
// Words that cannot be had leave the notice's English ones; the app still starts.
private suspend fun serverNoticeTexts(): JsAny = try {
    jsNoticeTexts(
        getString(StringRes.web_server_notice_unreachable),
        getString(StringRes.web_server_notice_get_connector),
        getString(StringRes.web_server_notice_connector_denied),
        getString(StringRes.web_server_notice_connector_unreachable),
        getString(StringRes.web_server_notice_get_connector_link),
        getString(StringRes.general_close),
        getString(StringRes.web_google_sign_in_incomplete),
        getString(StringRes.parrot_cloud_signup_closed),
        getString(StringRes.web_sealed_save_failed),
    )
} catch (e: Throwable) {
    println("PARROTWEB notice words failed: " + e.causes())
    jsNoTexts()
}

// Compose asks fonts.gstatic.com for any character no loaded font has (the tick, the dictionary's
// IPA letters) and draws a box until then, or for good offline. These fonts have every such
// character of the app's own text (web/tools/font-coverage-check.mjs) and Cyrillic; preloaded, they
// are the fallback for all text, so nothing is asked (docs/web-fonts-sw-plan.txt). Anything else is
// a box: stopFontDownloads (NoFontDownloads.kt) keeps Compose from asking Google for it.
// One weight only: skiko picks a fallback by glyph alone (fallbackForChar), so a bold file is never
// drawn and bold text that falls back is drawn as synthetic bold.
private val fallbackFontFiles = listOf(
    "ui-fonts/ParrotFallbackSans.ttf",
    "ui-fonts/ParrotFallbackSymbols.ttf",
    "ui-fonts/ParrotFallbackCJK.ttf",
    "ui-fonts/ParrotFallbackArabic.ttf",
    "ui-fonts/ParrotFallbackMath.ttf",
    "ui-fonts/ParrotFallbackEmoji.ttf",
)
private fun jsFontFile(path: String): Promise<JsAny> = js(
    """fetch(path).then((r) => r.ok ? r.arrayBuffer() : Promise.reject(new Error(path + " not found (" + r.status + ")")))
        .then((buffer) => new Int8Array(buffer))""",
)
// A font that cannot be had leaves the toolkit's own behaviour; the app still starts.
private suspend fun loadFallbackFonts(): List<FontFamily> = fallbackFontFiles.mapNotNull { path ->
    try {
        val bytes = jsFontFile(path).await<JsAny>()
        FontFamily(Font(path, ByteArray(jsLength(bytes)) { jsByteAt(bytes, it) }))
    } catch (e: Throwable) {
        println("PARROTWEB fallback font failed: " + e.causes())
        null
    }
}

// The tab came back from "Continue with Google" with a code (cloud-config.js took it).
private fun jsGoogleReturned(): Boolean = js("!!globalThis.parrotCloud?.returned")
// True once per load: the screen has still to take the user to the account screen (LandingPage.kt).
internal fun jsTakeGoogleReturnRoute(): Boolean = js(
    """(() => {
        const c = globalThis.parrotCloud;
        if (!c?.returned || c.routed) return false;
        c.routed = true;
        return true;
    })()""",
)
// It came back with ?error, or with a code this browser holds no verifier for (cloud-config.js).
private fun jsGoogleFailed(): Boolean = js("globalThis.parrotCloud?.googleFailed === true")
private fun jsGoogleNewUserRefused(): Boolean = js("globalThis.parrotCloud?.googleNewUserRefused === true")

// A password reset link brought this load (cloud-config.js): its token, or that it had expired.
private fun jsTakeRecovery(): JsAny? = js("globalThis.parrotCloud?.takeRecovery?.() ?? null")
private fun jsRecoveryToken(r: JsAny): String = js("r.token ?? ''")
private fun jsRecoveryEmail(r: JsAny): String = js("r.email ?? ''")
private fun jsRecoveryExpired(r: JsAny): Boolean = js("r.expired === true")
internal fun jsGoTo(path: String) { js("window.location.assign(path)") }

// "Set a new password" before anything else, then a fresh load of Settings > Parrot Cloud to sign in.
@Composable
private fun PasswordRecoveryGate(reset: CloudPasswordResetRepository, content: @Composable () -> Unit) {
    val recovery = remember { jsTakeRecovery() } // taken once: the token leaves the global
    val token = remember { recovery?.let(::jsRecoveryToken).orEmpty() }
    val email = remember { recovery?.let(::jsRecoveryEmail).orEmpty() }
    val expired = remember { recovery?.let(::jsRecoveryExpired) == true }
    if (token.isEmpty() && !expired) return content()
    // shortcut: the system's light or dark, not the theme chosen in Settings; read that preference if anyone asks.
    ParrotTheme(if (isSystemInDarkTheme()) EmberMode.Night else EmberMode.Day) {
        SetNewPasswordScreen(
            expired = expired,
            email = email,
            onSave = { reset.setNewPassword(token, it) },
            onRequestReset = reset::requestReset,
            onOpenParrot = { jsGoTo("/") },
            onDone = { jsGoTo(PageAddress.CLOUD) },
        )
    }
}

// The loader (first-load.js) waits for these: "parrot-first-frame" ends it, "parrot-start-failed" shows its error with Retry.
private fun jsSignalLoader(type: String): Unit = js("{ dispatchEvent(new Event(type)); }")
// The step the start has reached, left for the next visit when this one never draws (first-load.js clears it on the first frame).
private fun jsStartStep(step: String): Unit = js("{ try { localStorage.setItem('parrot-start-step', step); } catch (e) {} }")
private fun jsForgetStartStep(): Unit = js("{ try { localStorage.removeItem('parrot-start-step'); } catch (e) {} }")
// The step the last visit stopped at without drawing, read by first-load.js; null when it drew.
private fun jsUndrawnStart(): String? = js("globalThis.parrotUndrawnStart ?? null")

/** A start that never drew its first frame (QA-BUG-3961); its stage says the step it last reached. */
private class WebStartNeverDrew : Exception()

private fun Analytics.reportUndrawnStart() {
    val step = jsUndrawnStart() ?: return
    println("PARROTWEB last visit never drew, stopped at $step")
    logException(WebStartNeverDrew(), DiagnosticContext(operation = "web_start", stage = step, outcome = "never_drew"))
}

private fun Throwable.causes(): String =
    generateSequence(this) { it.cause }.joinToString(" <- ") { "${it::class.simpleName}: ${it.message?.take(200)}" }

@OptIn(ExperimentalComposeUiApi::class, ExperimentalResourceApi::class)
fun main() {
    jsKeepWasmMemory(kotlin.wasm.unsafe.wasmMemory)
    if (isAudiobookConverter()) {
        startAudiobookConverter()
        return
    }
    MainScope().launch {
        var step = "tab_turn"
        var analytics: Analytics? = null
        try {
            if (!takeTurn()) {
                jsShowMessage(TAB_PAGE_CSS, "Parrot is already open in another tab. Close that tab, then reload this one.")
                return@launch
            }
            jsStepBackWhenAsked()
            val reset = jsResetAsked()
            step = "settings"; jsStartStep(step)
            jsSettingsReady().await<JsAny?>()
            if (reset) jsClearBooksAndSettings().await<JsAny?>()
            installParrotReader()
            installParrotBooks()
            installServerNotice(serverNoticeTexts())
            installTraceCheck()
            jsBooksReady().await<JsAny?>()
            EpubReaderBridgeRegistry.register(WebEpubReaderBridge())
            step = "database"; jsStartStep(step)
            initBrowserDatabase(reset)
            step = "koin"; jsStartStep(step)
            val koin = initKoin(additionalModules = readwiseMockModules() + hardcoverMockModules()).koin
            analytics = koin.get<Analytics>().also { it.reportUndrawnStart() }
            val dropboxReturn = koin.get<com.retro99.server.dropbox.DropboxConfiguration>().redirectUri
            jsListenForDropboxReturn { com.retro99.server.dropbox.DropboxOAuthCallbackRegistry.shared.handleWebRedirect(it, dropboxReturn) }
            val manifests = koin.get<com.retro99.epub.api.EpubWebManifestReader>()
            jsSetDescribeEpub { path ->
                MainScope().promise {
                    manifests.readWebManifest(path).getOrElse { error -> throw IllegalStateException(error.message) }.toJsString()
                }
            }
            // The book-storage flag: read now (a restored session never signs in again) and each time the tab returns.
            koin.get<com.retro99.parrot.CloudBookStorageInitializer>().initialize()
            loadWebCovers(koin.getAll<AppInitializer>().filterIsInstance<CoilInitializer>().single())
            // Spike aid: resolve the root view model up front, so a wiring gap is named in one line.
            koin.get<com.retro99.parrot.navigation.RootNavigationViewModel>()
            loadEarlyStrings()
            checkKeptCodec()
            checkAddresses()
            val keptState = keptStateRegistry(reset)
            val fallbackFonts = loadFallbackFonts()
            val siteFrame = SiteFrame(koin.get(), koin.get(), koin.get(), koin.get())
            stopFontDownloads()
            step = "compose_viewport"; jsStartStep(step)
            ComposeViewport(viewportContainerId = "root", configure = { isA11YEnabled = true }) {
                // The app is drawn only once the fallback fonts are in, so no text asks Google first.
                val fonts = LocalFontFamilyResolver.current
                var fontsReady by remember { mutableStateOf(false) }
                LaunchedEffect(fonts) {
                    fallbackFonts.forEach { font ->
                        runCatching { fonts.preload(font) }.onFailure { println("PARROTWEB fallback font failed: " + it.causes()) }
                    }
                    fontsReady = true
                }
                // A reload comes back to the screen it showed (SessionSavedState.kt).
                // Wide windows get a site header and footer around the home tabs (SiteFrame.kt); the web's
                // library views (library/WebShelfViews.kt) and the front page for visitors.
                // ResourceReads.kt: a word, font or icon that cannot be read is left out; the app goes on.
                val composeReader = LocalResourceReader.current
                val resourceReads = remember(composeReader) { ResourceReads(composeReader) }
                if (fontsReady) LaunchedEffect(Unit) {
                    withFrameNanos { }
                    jsSignalLoader("parrot-first-frame")
                }
                if (fontsReady) CompositionLocalProvider(
                    LocalResourceReader provides resourceReads,
                    LocalSaveableStateRegistry provides keptState,
                    LocalHomeFrame provides siteFrame,
                ) {
                    // AriaStates.kt: tabs' selected and radios' checked for screen readers
                    // The wide-web flag is set here, so the login screens get it too (SiteFrame.kt).
                    ProvideWindowWidthClass {
                        ProvideWebPointerLayout {
                            AriaStates { PasswordRecoveryGate(koin.get()) { FrontPageGate { WebExtras { App() } } } } // WebExtras.kt: Offline bar, dropped books, install card
                        }
                    }
                    BrowserBackButton()
                }
            }
            step = "app_triggers"
            startAppTriggers(koin.get(), koin.get())
            startScreenReaderAnnouncements(koin.get(), koin.get()) // ScreenReader.kt, SyncAnnouncements.kt
            keepClosingPushReady(koin.get(), koin.get(), koin.get(), koin.get())
            syncNewBooks(koin.get(), koin.get())

            // The sign-in that was waiting for this code went away with the page, so the shared
            // sign-in is started again; the web launcher hands it the code instead of leaving
            // (PlatformCloudModule.wasmJs.kt). The account screen then asks "Connect this profile?".
            // A return that fails says so on the notice bar; the sign-in buttons stay as they were.
            // A new Google account the server refused (the address says "Database error saving new user") and
            // that the server confirms is closed says so; any other failure stays the general notice.
            if (jsGoogleFailed()) launch {
                if (jsGoogleNewUserRefused() && koin.get<CloudSignUpStatus>().isClosed()) showGoogleSignUpClosed() else showGoogleReturnFailed()
            }
            if (jsGoogleReturned()) launch {
                try {
                    koin.get<SignInCloudAccountUseCase>().signInWithGoogle()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    println("PARROTWEB google return failed: " + e.causes())
                    showGoogleReturnFailed()
                }
            }

            // Spike aid: no automation can drive the system file dialog, so `?import=<path>` (it may
            // be repeated) fetches a packed .epub served next to the app and imports it through the
            // same function the file picker ends in.
            val paths = jsImportPaths().lines().filter { it.isNotBlank() }
            if (paths.isNotEmpty()) delay(1500)
            // With `&together` the imports are started at once instead of one after another.
            val imports = paths.map { path ->
                launch(start = if (jsImportTogether()) CoroutineStart.DEFAULT else CoroutineStart.LAZY) {
                    val (result, took) = measureTimedValue {
                        val file: BrowserFile = jsFetchFile(path).await()
                        koin.get<FileImportManager>().importEpubFile(PlatformFile(WebFile.FileWrapper(file)))
                    }
                    println("PARROTWEB import of $path in ${took.inWholeMilliseconds} ms: $result")
                }
            }
            for (job in imports) job.join()
            // Check aid: `?mobi-check=<path>` runs a served file through the worker from Kotlin and
            // imports nothing (web/tools/mobi-worker-check.mjs).
            jsMobiCheckPath()?.let { path ->
                val (reply, took) = measureTimedValue { convertMobiOffThread(jsFetchFile(path).await()).await<MobiWorkerReply>() }
                println("PARROTWEB mobi-check of $path in ${took.inWholeMilliseconds} ms: ${reply.failure ?: "converted"}")
            }
        } catch (e: Throwable) {
            // One short line instead of a page of stack trace.
            println("PARROTWEB start failed at $step: " + e.causes())
            jsSignalLoader("parrot-start-failed")
            // Reported now when analytics is up; otherwise the stored step reports it on the next visit.
            analytics?.let {
                it.logException(e, DiagnosticContext(operation = "web_start", stage = step, outcome = "failed"))
                jsForgetStartStep()
            }
        }
    }
}
