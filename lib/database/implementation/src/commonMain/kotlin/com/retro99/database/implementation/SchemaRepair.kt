package com.retro99.database.implementation

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException

/** One CREATE TABLE / INDEX / TRIGGER / VIEW statement of the generated schema, and the name it makes. */
internal class SchemaObject(val name: String, val sql: String)

private val CREATE_STATEMENT = Regex(
    """^\s*CREATE\s+(?:UNIQUE\s+)?(?:TABLE|INDEX|TRIGGER|VIEW)\s+(?:IF\s+NOT\s+EXISTS\s+)?[`"\[]?([A-Za-z0-9_]+)""",
    RegexOption.IGNORE_CASE,
)

/**
 * What [AppDatabase.Schema] creates, read once per process by running its own `create` against a driver that only records
 * the statements (no platform SQLite needed, so it works on every target). Never a hand-written list.
 */
internal val expectedSchemaObjects: List<SchemaObject> by lazy {
    val recorded = mutableListOf<String>()
    AppDatabase.Schema.create(RecordingDriver(recorded))
    recorded.mapNotNull { sql -> CREATE_STATEMENT.find(sql)?.let { SchemaObject(it.groupValues[1], sql) } }
}

/**
 * QA-BUG-0649: a database at the current version can still lack tables the schema expects (QA-BUG-0647: cast_*).
 * Creates the missing tables, indexes, triggers and views with the schema's own statements; existing objects and data
 * are untouched, extra objects are ignored. Costs one sqlite_master query on a healthy database. Never throws.
 */
internal fun repairMissingSchemaObjects(
    driver: SqlDriver,
    expected: () -> List<SchemaObject> = { expectedSchemaObjects },
    log: (String) -> Unit = { Logger.withTag("Database").w { it } },
) {
    try {
        val wanted = expected()
        val present = driver.executeQuery(
            null,
            "SELECT name FROM sqlite_master",
            { cursor ->
                val names = mutableSetOf<String>()
                while (cursor.next().value) cursor.getString(0)?.let { names += it.lowercase() }
                QueryResult.Value(names)
            },
            0,
        ).value
        val missing = wanted.filter { it.name.lowercase() !in present }
        if (missing.isEmpty()) return
        val repaired = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (item in missing) {
            try {
                driver.execute(null, item.sql, 0)
                repaired += item.name
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Not Exception: sql.js failures on web are JsException.
                failed += item.name
            }
        }
        log("Database was missing ${missing.map { it.name }}; repaired $repaired" + if (failed.isEmpty()) "" else "; could not repair $failed")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Logger.withTag("Database").e(e) { "Schema check failed; opening the database as it is" }
    }
}

private class RecordingDriver(private val sink: MutableList<String>) : SqlDriver {
    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        sink += sql
        return QueryResult.Value(0L)
    }
    override fun <R> executeQuery(identifier: Int?, sql: String, mapper: (SqlCursor) -> QueryResult<R>, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<R> =
        error("Only schema creation is recorded")
    override fun newTransaction(): QueryResult<Transacter.Transaction> = error("Only schema creation is recorded")
    override fun currentTransaction(): Transacter.Transaction? = null
    override fun addListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) = Unit
    override fun removeListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) = Unit
    override fun notifyListeners(vararg queryKeys: String) = Unit
    override fun close() = Unit
}
