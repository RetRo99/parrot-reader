@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.dictionary

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.retro99.dictionary.resources.Res
import com.retro99.web.shims.BrowserFileSystem
import kotlinx.coroutines.await
import kotlin.js.Promise
import okio.Path.Companion.toPath
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

// sql.js is already in the page for the app's own database (index.html, BrowserSqlDriver.kt).
// initSqlJs gives the same promise every time, so this starts nothing new; open() cannot wait.
private fun jsKeepSqlJs() { js("globalThis.initSqlJs({ locateFile: (file) => file }).then((sqlJs) => { globalThis.parrotSqlJs = sqlJs; })") }
private fun jsNewBytes(size: Int): JsAny = js("new Uint8Array(size)")
private fun jsCopyIn(memory: JsAny, target: JsAny, offset: Int, address: Int, size: Int) { js("target.set(new Uint8Array(memory.buffer, address, size), offset)") }
private fun jsOpen(bytes: JsAny): JsAny = js("new globalThis.parrotSqlJs.Database(bytes)")
// The bundled pack fetched and checked in JS (the service worker keeps it for offline use), held
// by path until sql.js opens it. False (no crypto.subtle off https, a failed fetch, other bytes):
// the shared code's own copy and check run instead. Res.getUri puts the page's address in front of
// Compose's "./composeResources/..." path; Compose itself fetches that path against <base>.
private fun jsInstallBundled(path: String, uri: String, size: Double, sha256: String): Promise<JsBoolean> = js("""(async () => {
    try {
        if (globalThis.parrotBundled?.has(path)) return true;
        if (!globalThis.crypto?.subtle) return false;
        const relative = uri.startsWith(location.href) ? uri.slice(location.href.length) : uri;
        const url = new URL(relative, document.baseURI);
        const read = async (address) => {
            const response = await fetch(address);
            if (!response.ok) throw new Error(String(response.status));
            return new Uint8Array(await response.arrayBuffer());
        };
        let bytes = await read(url);
        if (bytes.length !== size) {
            const tail = await read(url.href + ".part2");
            if (bytes.length + tail.length !== size) return false;
            const joined = new Uint8Array(size);
            joined.set(bytes);
            joined.set(tail, bytes.length);
            bytes = joined;
        }
        const hash = [...new Uint8Array(await crypto.subtle.digest("SHA-256", bytes))].map((b) => b.toString(16).padStart(2, "0")).join("");
        if (hash !== sha256) return false;
        (globalThis.parrotBundled ??= new Map()).set(path, bytes);
        return true;
    } catch (error) { return false; }
})()""")
private fun jsBundled(path: String): JsAny? = js("globalThis.parrotBundled?.get(path) ?? null")
private fun jsForgetBundled(path: String) { js("globalThis.parrotBundled?.delete(path)") }
private fun jsPrepare(db: JsAny, sql: String): JsAny = js("db.prepare(sql)")
private fun jsBindString(stmt: JsAny, index: Int, value: String?) { js("(stmt.parrotParams ??= [])[index] = value") }
private fun jsStep(stmt: JsAny): Boolean = js("(stmt.parrotParams && (stmt.bind(stmt.parrotParams), stmt.parrotParams = null), stmt.step())")
private fun jsString(stmt: JsAny, index: Int): String? = js("(stmt.get()[index] ?? null)")
private fun jsFree(stmt: JsAny) { js("stmt.free()") }

@Module
actual class PlatformDictionaryModule {
    // The bundled file is fetched in JS (installBundled) and open() gives it to sql.js, so the pack
    // is held once, in sql.js. A file in the web file system (web/shims BrowserFileSystem: the
    // fallback copy) is handed over the same way: the file system then keeps only the size.
    @Single
    fun platform(): DictionaryPlatform = object : DictionaryPlatform {
        init { jsKeepSqlJs() }
        private var opened: Pair<String, SqlDriver>? = null
        override val packRoot = "/packs"
        // Nothing is stored, and the browser's storage estimate cannot be asked without waiting.
        override fun availableBytes(): Long = Long.MAX_VALUE
        // GitHub's release files carry no CORS headers; the web's pack comes with each deploy.
        override val canUpdate = false
        // Kept for the life of the page: a pack file never changes under its path (the version is
        // in it), and its bytes were handed over, so the file system cannot give them again.
        override fun open(path: String): SqlDriver = opened?.takeIf { it.first == path }?.second
            ?: (jsBundled(path)?.let { bytes -> DictionaryDriver(jsOpen(bytes)).also { jsForgetBundled(path) } }
                ?: BrowserFileSystem.handOver(path.toPath()) { DictionaryDriver(jsOpen(toJsBytes(it))) }).also { opened = path to it }
        // The bundled file goes from fetch to sql.js without a Kotlin ByteArray: Res.readBytes copies
        // the entire pack into the wasm memory, which then never shrinks.
        override suspend fun installBundled(path: String, size: Long, sha256: String): Boolean = opened?.first == path ||
            jsInstallBundled(path, Res.getUri("files/english.sqlite"), size.toDouble(), sha256).await<JsBoolean>().toBoolean()
        override suspend fun readBundled(): ByteArray {
            val first = readBundledDictionary()
            return if (first.size.toLong() == ENGLISH_PACK.files.single().size) first
            else first + Res.readBytes("files/english.sqlite.part2")
        }
    }
}

// One call per megabyte through the wasm memory: a call per byte is far too slow for the pack.
private fun toJsBytes(bytes: ByteArray): JsAny {
    val target = jsNewBytes(bytes.size)
    val piece = 1 shl 20
    withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(piece)
        for (start in bytes.indices step piece) {
            val size = minOf(piece, bytes.size - start)
            for (i in 0 until size) (memory + i).storeByte(bytes[start + i])
            jsCopyIn(wasmMemory, target, start, memory.address.toInt(), size)
        }
    }
    return target
}

/** Reads only, text only: the result types used by the dictionary queries. */
private class DictionaryDriver(private val db: JsAny) : SqlDriver {
    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        val stmt = jsPrepare(db, sql)
        return try {
            binders?.invoke(object : SqlPreparedStatement {
                override fun bindString(index: Int, string: String?) = jsBindString(stmt, index, string)
                override fun bindBytes(index: Int, bytes: ByteArray?) = readOnly()
                override fun bindLong(index: Int, long: Long?) = readOnly()
                override fun bindDouble(index: Int, double: Double?) = readOnly()
                override fun bindBoolean(index: Int, boolean: Boolean?) = readOnly()
            })
            mapper(object : SqlCursor {
                override fun next(): QueryResult<Boolean> = QueryResult.Value(jsStep(stmt))
                override fun getString(index: Int): String? = jsString(stmt, index)
                override fun getLong(index: Int): Long? = readOnly()
                override fun getDouble(index: Int): Double? = readOnly()
                override fun getBoolean(index: Int): Boolean? = readOnly()
                override fun getBytes(index: Int): ByteArray? = readOnly()
            })
        } finally { jsFree(stmt) }
    }

    private fun readOnly(): Nothing = error("The dictionary database is read as text only")
    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> = readOnly()
    override fun newTransaction(): QueryResult<Transacter.Transaction> = readOnly()
    override fun currentTransaction(): Transacter.Transaction? = null
    override fun addListener(vararg queryKeys: String, listener: Query.Listener) = Unit
    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = Unit
    override fun notifyListeners(vararg queryKeys: String) = Unit
    override fun close() = Unit
}
