@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.database.implementation

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import kotlinx.coroutines.await
import kotlin.js.Promise

// shortcut: SQLite in the page's own thread (sql.js), held in memory. It lets the app's blocking
// database calls run in a browser for the spike. A real web version needs the asynchronous driver
// with storage, and whole numbers above 2^53 lose precision here.
//
// Kept across reloads in IndexedDB (database "parrot", object store "databases"): a snapshot of
// the whole database (sql.js export) now and then, and between snapshots a log of the write
// statements, a small IndexedDB write a moment after each change. db-journal.js
// (globalThis.parrotJournal) keeps both and says how; a closing page's last writes also go to
// localStorage. Reading IndexedDB cannot be done while a driver is created, so
// initBrowserDatabase reads every record into memory first (globalThis.parrotDb.saved) and a
// driver opens from the snapshot and runs the log on it.

private fun jsInitSqlJs(): Promise<JsAny> = js("globalThis.initSqlJs({ locateFile: (file) => file })")
private fun jsOpenDatabase(sqlJs: JsAny, bytes: JsAny?): JsAny = js("(bytes ? new sqlJs.Database(bytes) : new sqlJs.Database())")
private fun jsCloseDatabase(db: JsAny) { js("db.close()") }
private fun jsLoadSaved(reset: Boolean): Promise<JsAny?> = js(
    """(async () => {
        const wait = (request) => new Promise((resolve, reject) => {
            request.onsuccess = () => resolve(request.result);
            request.onerror = () => reject(request.error);
        });
        const connect = () => {
            const open = indexedDB.open("parrot", 1);
            open.onupgradeneeded = () => open.result.createObjectStore("databases");
            return wait(open);
        };
        if (reset) await wait(indexedDB.deleteDatabase("parrot"));
        const idb = await connect();
        const store = idb.transaction("databases").objectStore("databases");
        const [keys, values] = await Promise.all([wait(store.getAllKeys()), wait(store.getAll())]);
        const saved = {};
        keys.forEach((key, i) => { saved[key] = values[i]; });
        // saves (snapshots), lastSave and logWrites are spike aids, readable from the browser console.
        const db = globalThis.parrotDb = { idb, saved, lastSave: null, saves: 0, logWrites: 0, reconnecting: null };
        // Safari closes the connection under a background page, clearing site data does too
        // (db-journal.js reconnects when a write finds it closed).
        db.reconnect = () => db.reconnecting ||= connect()
            .then((idb) => { db.idb = idb; }, (e) => console.error("Parrot database could not reopen: " + e))
            .finally(() => { db.reconnecting = null; });
        return null;
    })()""",
)
private fun jsSaved(name: String): JsAny? = js("(globalThis.parrotDb.saved[name] || null)")
// export() closes and reopens the database: it must not run inside a transaction.
private fun jsSnapshot(db: JsAny, name: String) { js("globalThis.parrotJournal.snapshot(db, name)") }
// Where iPhone moves the database file aside: snapshot and log under another name, newest three kept.
private fun jsSetAside(name: String): String? = js("globalThis.parrotJournal.setAside(name)")
private fun jsDeleteSaved(name: String) { js("globalThis.parrotJournal.remove(name)") }
private fun jsRecord(name: String, sql: String, params: JsAny?) { js("globalThis.parrotJournal.record(name, sql, params)") }
private fun jsPageHidden() { js("globalThis.parrotJournal.hidden()") }
// Runs the writes the snapshot is missing; answers how many ran, -1 if they could not.
private fun jsReplay(db: JsAny, name: String): Int = js("globalThis.parrotJournal.replay(db, name)")
private fun jsSnapshotDue(name: String): Boolean = js("globalThis.parrotJournal.snapshotDue(name)")
private fun jsWrittenSinceSnapshot(name: String): Boolean = js("globalThis.parrotJournal.writtenSinceSnapshot(name)")
private fun jsAfter(ms: Int, run: () -> Unit) { js("setTimeout(() => run(), ms)") }
private fun jsOnPageHidden(run: () -> Unit) {
    js("(addEventListener('pagehide', () => run()), document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') run(); }))")
}
private fun jsPrepare(db: JsAny, sql: String): JsAny = js("db.prepare(sql)")
private fun jsNewArray(): JsAny = js("[]")
private fun jsSetNull(a: JsAny, i: Int) { js("a[i] = null") }
private fun jsSetNumber(a: JsAny, i: Int, v: Double) { js("a[i] = v") }
private fun jsSetString(a: JsAny, i: Int, v: String) { js("a[i] = v") }
private fun jsNewBytes(size: Int): JsAny = js("new Uint8Array(size)")
private fun jsSetByte(bytes: JsAny, i: Int, v: Int) { js("bytes[i] = v") }
private fun jsSetAny(a: JsAny, i: Int, v: JsAny) { js("a[i] = v") }
private fun jsBind(stmt: JsAny, params: JsAny) { js("stmt.bind(params)") }
private fun jsStep(stmt: JsAny): Boolean = js("stmt.step()")
private fun jsRow(stmt: JsAny): JsAny = js("stmt.get()")
private fun jsFree(stmt: JsAny) { js("stmt.free()") }
private fun jsRowsModified(db: JsAny): Int = js("db.getRowsModified()")
private fun jsIsNull(row: JsAny, i: Int): Boolean = js("row[i] === null || row[i] === undefined")
private fun jsString(row: JsAny, i: Int): String = js("String(row[i])")
private fun jsNumber(row: JsAny, i: Int): Double = js("Number(row[i])")
private fun jsLength(row: JsAny, i: Int): Int = js("row[i].length")
private fun jsByteAt(row: JsAny, i: Int, j: Int): Int = js("row[i][j]")

private var sqlJs: JsAny? = null

/** A snapshot that is due waits this long, so a burst of writes ends first. */
private const val SNAPSHOT_DELAY_MS = 1000

/**
 * Loads SQLite into the page and reads the saved databases into memory. Call once, before anything
 * asks for the database. With [reset] the saved databases are removed first.
 */
suspend fun initBrowserDatabase(reset: Boolean = false) {
    if (sqlJs != null) return
    jsLoadSaved(reset).await<JsAny?>()
    sqlJs = jsInitSqlJs().await()
    jsOnPageHidden { jsPageHidden() }
}

/**
 * Opens the saved database [name], or a new one, at the app's schema version. Throws when the
 * saved one is unreadable, newer than the app or cannot be migrated; nothing is journaled or saved
 * from a failed open.
 */
internal fun openBrowserDriver(name: String): SqlDriver {
    var driver: BrowserSqlDriver? = null
    try {
        val opened = BrowserSqlDriver(name).also { driver = it }
        val current = AppDatabase.Schema.version
        val stored = opened.executeQuery(null, "PRAGMA user_version", { cursor ->
            cursor.next()
            QueryResult.Value(cursor.getLong(0) ?: 0L)
        }, 0).value
        if (stored > current) error("Saved database is version $stored, the app is at $current")
        if (stored != current) {
            // The log goes into a snapshot first, so a database moved aside after a failed
            // migration has every write.
            opened.save()
            // Not logged: a failed open leaves nothing behind, and a whole one is one snapshot.
            opened.unlogged {
                if (stored == 0L) AppDatabase.Schema.create(opened) else AppDatabase.Schema.migrate(opened, stored, current)
                opened.execute(null, "PRAGMA user_version = $current", 0)
            }
            opened.snapshot()
        }
        return opened
    } catch (e: Throwable) {
        driver?.discard()
        // sql.js fails with a JsException, which is no Exception: SafeDatabaseOpener would let it by
        // instead of moving the saved database aside and opening a new one.
        throw e as? Exception ?: IllegalStateException("Could not open the saved database $name", e)
    }
}

internal fun setBrowserDatabaseAside(name: String): String? = jsSetAside(name)
internal fun deleteBrowserDatabase(name: String) = jsDeleteSaved(name)

internal class BrowserSqlDriver(private val name: String) : SqlDriver {
    private val db = jsOpenDatabase(checkNotNull(sqlJs) { "initBrowserDatabase() has not run" }, jsSaved(name))
    private var timerRuns = false
    private var closed = false
    private var logging = true

    // A transaction's writes, recorded in the journal when it commits.
    private val transactionWrites = mutableListOf<Pair<String, JsAny?>>()

    init {
        // Before anything reads the database: the writes made since the snapshot.
        val replayed = jsReplay(db, name)
        if (replayed != 0) println("PARROTWEB journal of $name: $replayed writes run again")
        if (replayed > 0) changed()
    }

    // The write itself is already on its way to the log (db-journal.js).
    private fun changed() {
        if (jsSnapshotDue(name)) snapshotSoon()
    }

    private fun snapshotSoon() {
        if (timerRuns) return
        timerRuns = true
        jsAfter(SNAPSHOT_DELAY_MS) {
            timerRuns = false
            save()
        }
    }

    /** Writes the whole database as a new snapshot, when anything was written since the last one. */
    fun save() {
        if (closed || !jsWrittenSinceSnapshot(name)) return
        if (transaction != null) return snapshotSoon() // not inside a transaction: try again in a second
        jsSnapshot(db, name)
    }

    /** Writes the whole database as a new snapshot now. Not inside a transaction. */
    fun snapshot() = jsSnapshot(db, name)

    /** Runs [block] without recording its writes in the log; only a [snapshot] keeps them. */
    fun unlogged(block: () -> Unit) {
        logging = false
        try { block() } finally { logging = true }
    }

    /** Closes without saving. */
    fun discard() {
        if (closed) return
        closed = true
        jsCloseDatabase(db)
    }
    private val listeners = mutableMapOf<String, MutableSet<Query.Listener>>()
    private var transaction: Tx? = null

    private fun params(binders: (SqlPreparedStatement.() -> Unit)?): JsAny? =
        binders?.let { jsNewArray().also { params -> Binder(params).it() } }

    private fun prepared(sql: String, params: JsAny?): JsAny {
        val stmt = jsPrepare(db, sql)
        if (params != null) jsBind(stmt, params)
        return stmt
    }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        val params = params(binders)
        val rows = run(sql, params)
        when {
            !logging -> Unit // only a snapshot keeps it
            transaction == null -> {
                jsRecord(name, sql, params)
                changed()
            }
            else -> transactionWrites += sql to params
        }
        return QueryResult.Value(rows)
    }

    private fun run(sql: String, params: JsAny? = null): Long {
        val stmt = prepared(sql, params)
        try { while (jsStep(stmt)) Unit } finally { jsFree(stmt) }
        return jsRowsModified(db).toLong()
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        val stmt = prepared(sql, params(binders))
        return try { mapper(Cursor(stmt)) } finally { jsFree(stmt) }
    }

    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        val enclosing = transaction
        val tx = Tx(enclosing)
        if (enclosing == null) run("BEGIN TRANSACTION")
        transaction = tx
        return QueryResult.Value(tx)
    }

    override fun currentTransaction(): Transacter.Transaction? = transaction

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) {
        queryKeys.forEach { listeners.getOrPut(it) { mutableSetOf() }.add(listener) }
    }

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) {
        queryKeys.forEach { listeners[it]?.remove(listener) }
    }

    override fun notifyListeners(vararg queryKeys: String) {
        queryKeys.flatMap { listeners[it].orEmpty() }.distinct().forEach(Query.Listener::queryResultsChanged)
    }

    // Shared code closes a profile's driver and asks for a new one: the next open reads these bytes.
    override fun close() {
        save()
        discard()
    }

    private inner class Tx(override val enclosingTransaction: Transacter.Transaction?) : Transacter.Transaction() {
        override fun endTransaction(successful: Boolean): QueryResult<Unit> {
            if (enclosingTransaction == null) {
                run(if (successful) "END TRANSACTION" else "ROLLBACK TRANSACTION")
                if (successful) transactionWrites.forEach { (sql, params) -> jsRecord(name, sql, params) }
                transactionWrites.clear()
            }
            transaction = enclosingTransaction as Tx?
            if (transaction == null && successful) changed()
            return QueryResult.Unit
        }
    }
}

private class Binder(private val params: JsAny) : SqlPreparedStatement {
    override fun bindBytes(index: Int, bytes: ByteArray?) {
        if (bytes == null) return jsSetNull(params, index)
        val js = jsNewBytes(bytes.size)
        bytes.forEachIndexed { i, b -> jsSetByte(js, i, b.toInt() and 0xff) }
        jsSetAny(params, index, js)
    }
    override fun bindLong(index: Int, long: Long?) =
        if (long == null) jsSetNull(params, index) else jsSetNumber(params, index, long.toDouble())
    override fun bindDouble(index: Int, double: Double?) =
        if (double == null) jsSetNull(params, index) else jsSetNumber(params, index, double)
    override fun bindString(index: Int, string: String?) =
        if (string == null) jsSetNull(params, index) else jsSetString(params, index, string)
    override fun bindBoolean(index: Int, boolean: Boolean?) =
        if (boolean == null) jsSetNull(params, index) else jsSetNumber(params, index, if (boolean) 1.0 else 0.0)
}

private class Cursor(private val stmt: JsAny) : SqlCursor {
    private var row: JsAny? = null
    override fun next(): QueryResult<Boolean> {
        val has = jsStep(stmt)
        row = if (has) jsRow(stmt) else null
        return QueryResult.Value(has)
    }
    private fun <T> cell(index: Int, read: (JsAny) -> T): T? = row?.takeUnless { jsIsNull(it, index) }?.let(read)
    override fun getString(index: Int): String? = cell(index) { jsString(it, index) }
    override fun getLong(index: Int): Long? = cell(index) { jsNumber(it, index).toLong() }
    override fun getDouble(index: Int): Double? = cell(index) { jsNumber(it, index) }
    override fun getBoolean(index: Int): Boolean? = cell(index) { jsNumber(it, index) != 0.0 }
    override fun getBytes(index: Int): ByteArray? =
        cell(index) { r -> ByteArray(jsLength(r, index)) { j -> jsByteAt(r, index, j).toByte() } }
}
