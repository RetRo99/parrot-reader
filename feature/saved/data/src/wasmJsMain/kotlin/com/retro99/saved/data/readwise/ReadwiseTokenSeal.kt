package com.retro99.saved.data.readwise

import kotlinx.coroutines.await
import kotlin.js.Promise

/**
 * The token is sealed with AES-GCM under a key made by WebCrypto as non-extractable and kept in
 * IndexedDB ("parrot-readwise"): script can use it in this browser but never read it out.
 */
internal actual suspend fun sealReadwiseToken(token: String): String =
    jsReadwiseCrypt(true, token).await<JsString?>()?.toString() ?: error("Could not seal the token")

internal actual suspend fun openReadwiseToken(sealed: String): String? =
    runCatching { jsReadwiseCrypt(false, sealed).await<JsString?>()?.toString() }.getOrNull()

private fun jsReadwiseCrypt(seal: Boolean, value: String): Promise<JsString?> = js(
    """(async () => {
  const req = (r) => new Promise((ok, no) => { r.onsuccess = () => ok(r.result); r.onerror = () => no(r.error); });
  const open = indexedDB.open('parrot-readwise', 1);
  open.onupgradeneeded = () => open.result.createObjectStore('keys');
  const db = await req(open);
  let key = await req(db.transaction('keys').objectStore('keys').get('token'));
  if (!key) {
    if (!seal) return null;
    key = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
    await req(db.transaction('keys', 'readwrite').objectStore('keys').put(key, 'token'));
  }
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
