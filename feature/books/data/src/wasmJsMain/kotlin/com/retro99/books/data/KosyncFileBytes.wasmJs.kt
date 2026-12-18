@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.books.data

import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import kotlinx.coroutines.await

// book-import.mjs keeps the packed book in the Cache API and slices it by range (as the zip reader does).
private fun jsPackedSize(path: String): Promise<JsAny?> =
    js("(globalThis.parrotBooks ? globalThis.parrotBooks.packedSize(path) : Promise.resolve(-1))")
private fun jsReadPacked(path: String, offset: Double, length: Int): Promise<JsAny?> =
    js("globalThis.parrotBooks.readPacked(path, offset, length)")
private fun jsNumber(value: JsAny?): Double = js("Number(value)")
private fun jsLength(bytes: JsAny): Int = js("bytes.length")
private fun jsCopyToWasm(memory: JsAny, bytes: JsAny, size: Int, address: Int) { js("new Int8Array(memory.buffer, address, size).set(bytes)") }

private fun JsAny.toByteArray(): ByteArray {
    val size = jsLength(this)
    if (size == 0) return ByteArray(0)
    return withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(size)
        jsCopyToWasm(wasmMemory, this, size, memory.address.toInt())
        ByteArray(size) { i -> (memory + i).loadByte() }
    }
}

internal actual suspend fun openFileBytes(path: String): RandomAccessBytes? {
    if (jsNumber(jsPackedSize(path).await<JsAny?>()) < 0) return null
    return RandomAccessBytes { offset, length ->
        jsReadPacked(path, offset.toDouble(), length).await<JsAny?>()?.toByteArray() ?: ByteArray(0)
    }
}
