@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.books.data

// A book "file" on web is a manifest address, or a library path that stands for one. Its size and
// hash are those of the packed .epub it was unpacked from, recorded by book-import.mjs at import.
// The hash is the browser's own SHA-256 over the whole file, in hex: what the phones compute.
private fun jsHashOf(path: String): String? = js("((globalThis.parrotBooks && globalThis.parrotBooks.hashOf(path)) || null)")
private fun jsSizeOf(path: String): Double = js("((globalThis.parrotBooks && globalThis.parrotBooks.sizeOf(path)) || 0)")

actual fun calculateFileContentHash(filePath: String): String =
    jsHashOf(filePath) ?: error("No imported book at $filePath")

internal actual fun fileSizeBytes(filePath: String): Long = jsSizeOf(filePath).toLong()
