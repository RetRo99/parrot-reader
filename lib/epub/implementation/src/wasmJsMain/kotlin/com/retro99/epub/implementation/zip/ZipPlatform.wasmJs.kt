@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.epub.implementation.zip

import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import kotlinx.coroutines.await

// A book "file" on web is a path that stands for a book (a staging path or a library path, see
// WebBookFiles.kt). The packed .epub it was unpacked from is kept in the book's cache, and
// book-import.mjs reads slices of it for us. Nothing is held in memory between reads.
private fun jsPackedSize(path: String): Promise<JsAny?> =
    js("(globalThis.parrotBooks ? globalThis.parrotBooks.packedSize(path) : Promise.resolve(-1))")
private fun jsReadPacked(path: String, offset: Double, length: Int): Promise<JsAny?> =
    js("globalThis.parrotBooks.readPacked(path, offset, length)")
private fun jsNumber(value: JsAny?): Double = js("Number(value)")
// Null when the data is not DEFLATE data.
private fun jsInflate(memory: JsAny, address: Int, size: Int, uncompressedSize: Int): JsAny? = js(
    """(() => {
        try { return globalThis.parrotBooks.inflateRaw(new Uint8Array(memory.buffer, address, size), uncompressedSize); }
        catch (_) { return null; }
    })()""",
)
// The inflated start of data that may end early, at most `limit` bytes; null when the data is not DEFLATE data.
private fun jsInflatePrefix(memory: JsAny, address: Int, size: Int, limit: Int): JsAny? = js(
    """(() => {
        try { return globalThis.parrotBooks.inflateRawPrefix(new Uint8Array(memory.buffer, address, size), limit); }
        catch (_) { return null; }
    })()""",
)
private fun jsLength(bytes: JsAny): Int = js("bytes.length")
private fun jsBlobSize(file: JsAny): Double = js("file.size")
private fun jsReadBlob(file: JsAny, offset: Double, length: Int): Promise<JsAny> =
    js("file.slice(offset, offset + length).arrayBuffer().then((buffer) => new Int8Array(buffer))")
private fun jsCopyToWasm(memory: JsAny, bytes: JsAny, size: Int, address: Int) { js("new Int8Array(memory.buffer, address, size).set(bytes)") }

// One copy into the wasm memory, then read from there: a call per byte is far too slow.
private fun JsAny.toByteArray(): ByteArray {
    val size = jsLength(this)
    if (size == 0) return ByteArray(0)
    return withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(size)
        jsCopyToWasm(wasmMemory, this, size, memory.address.toInt())
        ByteArray(size) { i -> (memory + i).loadByte() }
    }
}

/** Null for a path that stands for no book, and for a book that kept no packed file. */
actual suspend fun openRandomAccessSource(path: String): RandomAccessSource? {
    val size = jsNumber(jsPackedSize(path).await<JsAny?>())
    return if (size < 0) null else PackedFileSource(path, size.toLong())
}

private class PackedFileSource(private val path: String, override val size: Long) : RandomAccessSource {
    override suspend fun readFully(position: Long, length: Int): ByteArray {
        val slice = jsReadPacked(path, position.toDouble(), length).await<JsAny?>()?.toByteArray()
        if (slice == null || slice.size != length) throw ZipFormatException("Read past the end of the file")
        return slice
    }

    override fun close() = Unit
}

/** A picked browser file, independent of the library and its storage. */
internal fun localEpubSource(file: JsAny): RandomAccessSource = object : RandomAccessSource {
    override val size = jsBlobSize(file).toLong()

    override suspend fun readFully(position: Long, length: Int): ByteArray {
        val slice = jsReadBlob(file, position.toDouble(), length).await().toByteArray()
        if (slice.size != length) throw ZipFormatException("Read past the end of the file")
        return slice
    }

    override fun close() = Unit
}

// The browser's own inflate is asynchronous; fflate's (already bundled for the import) is not.
internal actual fun inflateRaw(data: ByteArray, uncompressedSize: Int): ByteArray {
    val inflated = withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(data.size.coerceAtLeast(1))
        for (i in data.indices) (memory + i).storeByte(data[i])
        jsInflate(wasmMemory, memory.address.toInt(), data.size, uncompressedSize)
    } ?: throw ZipFormatException("Corrupt DEFLATE data")
    if (jsLength(inflated) != uncompressedSize) throw ZipFormatException("Truncated DEFLATE data")
    return inflated.toByteArray()
}

internal actual fun inflateRawPrefix(data: ByteArray, limit: Int): ByteArray {
    val inflated = withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(data.size.coerceAtLeast(1))
        for (i in data.indices) (memory + i).storeByte(data[i])
        jsInflatePrefix(wasmMemory, memory.address.toInt(), data.size, limit)
    } ?: throw ZipFormatException("Corrupt DEFLATE data")
    return inflated.toByteArray()
}
