package com.retro99.server.dropbox.di

import com.retro99.server.dropbox.DropboxConfiguration
import com.retro99.server.dropbox.DropboxNetwork
import com.retro99.server.dropbox.DropboxTokenStorage
import com.retro99.server.dropbox.browserConnectionUnmetered
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import kotlin.js.Promise

@Module
actual class PlatformDropboxModule {
    // cloud-config.js sets the key only outside a release, and only where the return page is on the
    // Dropbox app console's list; anywhere else the key is blank and Dropbox stays off.
    @Single
    fun provideDropboxConfiguration(): DropboxConfiguration = DropboxConfiguration(jsDropboxKey(), jsDropboxRedirect())

    @Single
    fun provideDropboxNetwork(): DropboxNetwork = DropboxNetwork {
        browserConnectionUnmetered(jsOnLine(), jsSaveData()?.toBoolean(), jsConnectionType()?.toString(), jsEffectiveType()?.toString())
    }

    @Single
    fun provideDropboxTokenStorage(): DropboxTokenStorage = WebDropboxTokenStorage
}

private fun jsDropboxKey(): String = js("globalThis.parrotDropbox?.key ?? ''")
private fun jsDropboxRedirect(): String = js("globalThis.parrotDropbox?.redirect ?? ''")
private fun jsOnLine(): Boolean = js("navigator.onLine !== false")
private fun jsSaveData(): JsBoolean? = js("navigator.connection?.saveData ?? null")
private fun jsConnectionType(): JsString? = js("navigator.connection?.type ?? null")
private fun jsEffectiveType(): JsString? = js("navigator.connection?.effectiveType ?? null")

/**
 * The refresh token never sits in localStorage as itself: it is sealed with AES-GCM under a key made by
 * WebCrypto as non-extractable and kept in IndexedDB ("parrot-dropbox"), as ReadwiseTokenSeal.kt does.
 * Script on this page can still use the key, but the token cannot be copied out of the browser's files.
 */
private object WebDropboxTokenStorage : DropboxTokenStorage {
    override suspend fun seal(token: String): String =
        // A rejected promise is a JsException (a Throwable, not an Exception): make it the IllegalStateException signIn handles.
        try {
            jsDropboxCrypt(true, token).await<JsString?>()?.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        } ?: error("Could not seal the token")

    override suspend fun open(stored: String): String? =
        try {
            jsDropboxCrypt(false, stored).await<JsString?>()?.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
}

private fun jsDropboxCrypt(seal: Boolean, value: String): Promise<JsString?> = js(
    """(async () => {
  const req = (r) => new Promise((ok, no) => { r.onsuccess = () => ok(r.result); r.onerror = () => no(r.error); });
  // One load per page, so two first seals at once cannot each make and store a key. A failure is not cached.
  const load = async () => {
    const open = indexedDB.open('parrot-dropbox', 1);
    open.onupgradeneeded = () => open.result.createObjectStore('keys');
    const db = await req(open);
    let key = await req(db.transaction('keys').objectStore('keys').get('token'));
    if (!key && seal) {
      key = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
      await req(db.transaction('keys', 'readwrite').objectStore('keys').put(key, 'token'));
    }
    db.close();
    return key;
  };
  // Seals and opens load apart: a seal that joined an open's load would get no key when none exists yet.
  const g = globalThis, slot = seal ? 'parrotDropboxSealKey' : 'parrotDropboxKey';
  let loading = g[slot];
  if (!loading) { loading = g[slot] = load(); loading.catch(() => { if (g[slot] === loading) g[slot] = null; }); }
  const key = await loading;
  if (!key) { if (g[slot] === loading) g[slot] = null; return null; } // no key yet: a later seal may make one
  if (seal) {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const data = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, new TextEncoder().encode(value)));
    const all = new Uint8Array(iv.length + data.length); all.set(iv); all.set(data, iv.length);
    return 'wc1:' + btoa(String.fromCharCode(...all));
  }
  if (!value.startsWith('wc1:')) return null;
  const bytes = Uint8Array.from(atob(value.slice(4)), (c) => c.charCodeAt(0));
  const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: bytes.slice(0, 12) }, key, bytes.slice(12));
  return new TextDecoder().decode(plain);
})()"""
)
