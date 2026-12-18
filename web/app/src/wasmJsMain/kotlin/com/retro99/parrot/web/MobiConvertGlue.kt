@file:JsModule("./mobi-convert.mjs")
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.parrot.web

import io.github.vinceglb.filekit.BrowserFile
import kotlin.js.Promise

/**
 * Either [epub], or [failure] with [detail]. [failure] is the name of a MobiFailure, WorkerFailed
 * (the converter could not run: not the book's fault) or TimedOut.
 */
external interface MobiWorkerReply : JsAny {
    val epub: BrowserFile?
    val failure: String?
    val detail: String?
}

/** The MOBI or AZW3 [file] converted in a Web Worker (see mobi-convert.mjs). The app imports through book-import.mjs; this is for `?mobi-check=`. */
external fun convertMobiOffThread(file: BrowserFile): Promise<MobiWorkerReply>
