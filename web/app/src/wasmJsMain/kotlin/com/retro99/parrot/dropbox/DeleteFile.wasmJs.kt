@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.parrot.dropbox

import com.retro99.books.data.transfer.BookFileTransferFileStore
import kotlinx.coroutines.await
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

// book-import.mjs: a book path's cache goes with its last path; "/covers/<id>" is a kept Dropbox cover.
private fun jsDeleteFile(path: String): Promise<JsAny?> = js("globalThis.parrotBooks.deleteFile(path)")
private fun jsKeepDropboxCover(memory: JsAny, bookUuid: String, address: Int, size: Int): Promise<JsString> =
    js("globalThis.parrotBooks.keepDropboxCover(bookUuid, new Int8Array(memory.buffer, address, size).slice())")

internal actual suspend fun deleteFile(path: String) {
    // A rejected promise is a JsException (a Throwable, not an Exception): nothing to keep, so it is dropped here.
    try {
        jsDeleteFile(path).await<JsAny?>()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
    }
}

// The phones' writeCover saves picture bytes; the web's takes an address (WebBookFiles.kt), so the picture
// goes to the browser's book store here. Full storage (QuotaExceededError) becomes an exception the caller drops.
internal actual suspend fun keepCoverPicture(covers: BookFileTransferFileStore, bookUuid: String, bytes: ByteArray): String {
    val keeping = withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(bytes.size.coerceAtLeast(1))
        for (i in bytes.indices) (memory + i).storeByte(bytes[i])
        jsKeepDropboxCover(wasmMemory, bookUuid, memory.address.toInt(), bytes.size)
    }
    return try {
        keeping.await<JsString>().toString()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        throw IllegalStateException("Cover not kept")
    }
}
