@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.retro99.catalogue.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.await
import kotlinx.coroutines.withContext
import kotlin.js.Promise
import kotlin.uuid.Uuid
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import org.koin.core.annotation.Single

// A catalogue download on web is staged in the browser's book store (book-import.mjs), where a
// Parrot Cloud download goes: pieces in the page's memory, then unpacked into the book's cache.
// A staging path stands for the book from then on, until it is moved to the library (the shared
// importer, through WebBookFileTransferFileStore) or deleted.
private fun jsStage(memory: JsAny, path: String, offset: Double, address: Int, size: Int) {
    js("globalThis.parrotBooks.stage(path, offset, new Int8Array(memory.buffer, address, size).slice())")
}
private fun jsUnstage(path: String) { js("globalThis.parrotBooks.unstage(path)") }
private fun jsFinishStaged(path: String): Promise<JsAny?> = js("globalThis.parrotBooks.finishStaged(path)")
private fun jsManifest(path: String): String? = js("globalThis.parrotBooks.manifestOf(path)")
private fun jsRemember(path: String, manifest: String): Promise<JsAny?> = js("globalThis.parrotBooks.remember(path, manifest)")
private fun jsForget(path: String): Promise<JsAny?> = js("globalThis.parrotBooks.forget(path)")
private fun jsSize(path: String): Double = js("globalThis.parrotBooks.sizeOf(path)")
private fun jsHash(path: String): String? = js("globalThis.parrotBooks.hashOf(path)")
private fun jsPaths(prefix: String): JsArray<JsString> = js("globalThis.parrotBooks.paths().filter((p) => p.startsWith(prefix))")

@Single(binds = [CatalogueStagingFiles::class])
class WebCatalogueStagingFiles : CatalogueStagingFiles {
    // Written and closed, not yet unpacked.
    private val unfinished = mutableSetOf<String>()

    override fun newPartPath(profileId: String): String =
        "/${CatalogueStagingFiles.DIRECTORY}/${profileId.encodeForPath()}/${Uuid.random()}${CatalogueStagingFiles.PART_SUFFIX}"

    override suspend fun openForWriting(path: String): StagingWriter {
        delete(path)
        return object : StagingWriter {
            private var written = 0L
            override fun write(buffer: ByteArray, length: Int) {
                withScopedMemoryAllocator { allocator ->
                    val memory = allocator.allocate(length)
                    for (i in 0 until length) (memory + i).storeByte(buffer[i])
                    jsStage(wasmMemory, path, written.toDouble(), memory.address.toInt(), length)
                }
                written += length
            }
            override fun close() {
                if (written > 0) unfinished += path
            }
        }
    }

    // Unknown in a browser (the storage estimate is shared with everything else the page keeps).
    override suspend fun freeSpaceBytes(): Long? = null

    override suspend fun size(path: String): Long = jsSize(path).toLong()

    // Downloaded bytes are counted before we know whether the file needs conversion.
    override suspend fun prepareForCheck(path: String) {
        withContext(NonCancellable) { finish(path) }
    }

    override suspend fun sha256(path: String): String = jsHash(path) ?: error("No staged file: $path")

    override suspend fun rename(from: String, to: String): Boolean {
        finish(from)
        val manifest = jsManifest(from) ?: return false
        jsRemember(to, manifest).await<JsAny?>()
        jsForget(from).await<JsAny?>()
        return true
    }

    override suspend fun delete(path: String) {
        unfinished -= path
        runCatching {
            jsUnstage(path)
            jsForget(path).await<JsAny?>()
        }
    }

    override suspend fun list(profileId: String): List<String> =
        runCatching { paths("/${CatalogueStagingFiles.DIRECTORY}/${profileId.encodeForPath()}/") }.getOrDefault(emptyList())

    override suspend fun deleteFoldersExcept(profileIds: Set<String>) {
        val kept = profileIds.map { "/${CatalogueStagingFiles.DIRECTORY}/${it.encodeForPath()}/" }
        runCatching { paths("/${CatalogueStagingFiles.DIRECTORY}/") }.getOrDefault(emptyList())
            .filter { path -> kept.none { path.startsWith(it) } }
            .forEach { delete(it) }
    }

    private suspend fun finish(path: String) {
        if (!unfinished.remove(path)) return
        try {
            jsFinishStaged(path).await<JsAny?>()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The checker will refuse a file the browser could not unpack.
        }
    }

    private fun paths(prefix: String): List<String> = jsPaths(prefix).toList().map { it.toString() }

    // The profile id is only a folder name here; keep it from adding folders.
    private fun String.encodeForPath(): String = replace("%", "%25").replace("/", "%2F")
}
