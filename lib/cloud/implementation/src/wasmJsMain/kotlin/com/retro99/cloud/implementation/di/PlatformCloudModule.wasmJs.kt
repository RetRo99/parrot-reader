@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.cloud.implementation.di

import com.retro99.cloud.implementation.CloudConfiguration
import com.retro99.cloud.implementation.CloudOAuthCallbackRegistry
import com.retro99.cloud.implementation.CloudOAuthUrlLauncher
import com.retro99.cloud.implementation.transfer.TusLocalFileSource
import com.retro99.network.implementation.getHttpEngine
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Module
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single

// The marker tells cloud-config.js, on the way back, that this tab's ?code belongs to Google sign-in.
private fun jsOpen(url: String) {
    js("(() => { try { sessionStorage.setItem('parrot-google-pending', '1'); } catch (_) {} window.location.assign(url); })()")
}
private fun jsOnline(): Boolean = js("navigator.onLine")
private fun jsSay(text: String) { js("globalThis.parrotShell?.say(text)") }

// Set before the app starts by cloud-config.js, next to index.html.
private fun jsCloudUrl(): String = js("globalThis.parrotCloud?.url ?? ''")
private fun jsCloudKey(): String = js("globalThis.parrotCloud?.key ?? ''")
private fun jsReturnTo(): String = js("globalThis.parrotCloud?.returnTo ?? ''")
private fun jsOrigin(): String = js("location.origin")

// The query the cloud sent the tab back with after "Continue with Google" (cloud-config.js), once.
private fun jsTakeReturnedQuery(): String? = js(
    """(() => {
        const returned = globalThis.parrotCloud?.returned;
        if (!returned || returned.taken) return null;
        returned.taken = true;
        return returned.query;
    })()""",
)
// Puts back the verifier of the sign-in that left the page. Answers false while the library has
// not yet stored the new one over it.
private fun jsRestoreVerifier(): Boolean = js(
    """(() => {
        const old = Object.entries(globalThis.parrotCloud.returned.verifiers);
        if (old.every(([key, value]) => localStorage.getItem(key) === value)) return false;
        for (const [key, value] of old) localStorage.setItem(key, value);
        return true;
    })()""",
)

private fun jsPackedSize(path: String): Double = js("((globalThis.parrotBooks && globalThis.parrotBooks.sizeOf(path)) || 0)")
private fun jsReadPacked(path: String, offset: Double, length: Int): Promise<JsAny?> = js("globalThis.parrotBooks.readPacked(path, offset, length)")
private fun jsLength(slice: JsAny): Int = js("slice.length")
private fun jsCopyToWasm(memory: JsAny, slice: JsAny, size: Int, address: Int) { js("new Int8Array(memory.buffer, address, size).set(slice)") }

@Module
actual class PlatformCloudModule {
    @Single
    fun provideCloudConfiguration(): CloudConfiguration =
        // The return address of "Continue with Google" is this page, not the phones' parrot://.
        jsReturnTo().let { returnTo ->
            CloudConfiguration(
                supabaseUrl = jsCloudUrl(),
                publishableKey = jsCloudKey(),
                redirectScheme = returnTo.substringBefore("://"),
                redirectHost = returnTo.substringAfter("://"),
                // This web app's own front page reads the reset link (cloud-config.js, Main.kt).
                passwordResetUrl = jsOrigin() + "/",
            )
        }

    @Single
    fun provideCloudOAuthUrlLauncher(): CloudOAuthUrlLauncher = object : CloudOAuthUrlLauncher {
        // The first press leaves the page for the cloud. When the tab has come back with a code,
        // the web app starts the shared sign-in again (Main.kt), and this second time nothing is
        // opened: the code goes to the shared entry the phones' link arrives at.
        override fun open(url: String) {
            val query = jsTakeReturnedQuery()
            if (query == null) {
                if (jsOnline()) return jsOpen(url)
                // Offline the browser would leave Parrot for its own "no internet" page: stay, say
                // why, and end the sign-in that is waiting, so the screen does not stay on "Signing in".
                jsSay("You are offline. Connect to the internet to continue with Google.")
                CloudOAuthCallbackRegistry.cancelPending("offline")
                return
            }
            MainScope().launch {
                // Making the address for this second start stored a new verifier, a moment later
                // (the library saves it in a coroutine of its own); the code belongs to the old one.
                withTimeoutOrNull(2000) { while (!jsRestoreVerifier()) delay(10) }
                CloudOAuthCallbackRegistry.handleRedirect("parrot://auth/callback?$query")
            }
        }
    }

    // An upload reads slices of the packed .epub that book-import.mjs kept in the book's cache.
    @Single
    fun provideTusLocalFileSource(): TusLocalFileSource = object : TusLocalFileSource {
        override suspend fun size(path: String): Long = jsPackedSize(path).toLong()
        override suspend fun read(path: String, offset: Long, length: Int): ByteArray {
            val slice = jsReadPacked(path, offset.toDouble(), length).await<JsAny?>()
                ?: error("This book kept no packed file to upload; import it again")
            val size = jsLength(slice)
            // One copy into the wasm memory, then read from there: a call per byte is far too slow.
            return withScopedMemoryAllocator { allocator ->
                val memory = allocator.allocate(size)
                jsCopyToWasm(wasmMemory, slice, size, memory.address.toInt())
                ByteArray(size) { i -> (memory + i).loadByte() }
            }
        }
    }

    @Single
    @Named("tus")
    fun provideTusHttpClient(): HttpClient = HttpClient(getHttpEngine())
}

// lib/network's browser engine for Parrot Cloud too: Ktor's own fails a fetch with a kotlin.Error,
// which the shared transfer and sync code (written for OkHttp and Darwin's IOException) does not
// catch, so a download or upload started offline hung for good. lib/network's engine throws an
// IOException instead. It shows no notice and skips Parrot Connector for these requests: both
// leave out a request with an apikey header or to the cloud's own address (server-notice.mjs,
// connector.mjs). One engine for every Supabase client: Ktor does not close an engine it is given.
private val cloudEngine: HttpClientEngine by lazy { getHttpEngine().create() }

internal actual fun platformCloudHttpEngine(): HttpClientEngine? = cloudEngine
