@file:OptIn(
    kotlin.js.ExperimentalWasmJsInterop::class,
    kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class,
    org.jetbrains.compose.resources.ExperimentalResourceApi::class,
)

package com.retro99.parrot.web

import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import kotlinx.coroutines.await
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.jetbrains.compose.resources.ResourceReader

// The file at a resource path, read once per page load and kept here (a Promise of its bytes);
// a failed read is forgotten, so the next one tries again. The path is relative to the app's
// folder, as Compose's own fetch has it (index.html's <base>).
private fun jsResourcePart(path: String, offset: Int, size: Int): Promise<JsAny> = js("""{
    const kept = globalThis.parrotResourceFiles ||= new Map();
    let file = kept.get(path);
    if (!file) {
        file = fetch(path).then((answer) => {
            if (!answer.ok) throw new Error(path + ": " + answer.status);
            return answer.arrayBuffer();
        });
        file.catch(() => kept.delete(path));
        kept.set(path, file);
    }
    return file.then((bytes) => new Uint8Array(bytes, offset, size < 0 ? bytes.byteLength - offset : size));
}""")
private fun jsLength(bytes: JsAny): Int = js("bytes.length")
private fun jsCopyToWasm(memory: JsAny, bytes: JsAny, size: Int, address: Int) { js("new Int8Array(memory.buffer, address, size).set(bytes)") }

private fun JsAny.toByteArray(): ByteArray {
    val size = jsLength(this)
    if (size == 0) return ByteArray(0)
    return withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(size)
        jsCopyToWasm(kotlin.wasm.unsafe.wasmMemory, this, size, memory.address.toInt())
        ByteArray(size) { i -> (memory + i).loadByte() }
    }
}

private class ResourceReadFailed(path: String, cause: Throwable) : Exception("Resource $path could not be read", cause)

/**
 * Compose's web reader goes through the browser's Cache API, and a refusal there (storage full,
 * an internal error, a body cut short) comes out as a JsException: a Throwable, not an Exception.
 * stringResource, Font and painterResource catch only Exception, so the failure ended the screen's
 * coroutines: its words stayed blank and no press or address change was answered any more.
 * This reader tries Compose's way twice, then fetches the file itself, and fails only with an
 * Exception, so a word that cannot be had is left blank and the app goes on.
 */
internal class ResourceReads(private val compose: ResourceReader) : ResourceReader {
    override suspend fun read(path: String): ByteArray = reading(path, { compose.read(path) }) {
        jsResourcePart(path, 0, -1).await<JsAny>().toByteArray()
    }

    override suspend fun readPart(path: String, offset: Long, size: Long): ByteArray =
        reading(path, { compose.readPart(path, offset, size) }) {
            jsResourcePart(path, offset.toInt(), size.toInt()).await<JsAny>().toByteArray()
        }

    override fun getUri(path: String): String = compose.getUri(path)

    private suspend fun reading(path: String, composeWay: suspend () -> ByteArray, ownWay: suspend () -> ByteArray): ByteArray {
        var failure: Throwable? = null
        for (attempt in 0..2) {
            try {
                return if (attempt < 2) composeWay() else ownWay()
            } catch (e: Throwable) {
                // A screen that went away cancels its reads; that is no failure to retry.
                currentCoroutineContext().ensureActive()
                if (e is CancellationException) throw e
                failure = e
                println("PARROTWEB resource read failed ($path, attempt ${attempt + 1}): ${e::class.simpleName}: ${e.message?.take(200)}")
                if (attempt == 0) delay(300)
            }
        }
        throw ResourceReadFailed(path, failure!!)
    }
}
