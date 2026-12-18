@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.books.data.copy

import kotlinx.coroutines.await
import kotlin.js.Promise

private fun jsFinishStaged(path: String): Promise<JsAny?> = js("globalThis.parrotBooks.finishStaged(path)")

// The network client leaves a download as staged pieces in the browser's book store
// (book-import.mjs); the import reads the unpacked book, as the reader does after its download.
internal actual suspend fun finishDownloadedFile(path: String) {
    jsFinishStaged(path).await<JsAny?>()
}
