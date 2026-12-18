package com.retro99.parrot.android.qa

import android.content.Context
import android.util.Log
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.retro99.database.implementation.SqlDriverFactory
import com.retro99.database.implementation.di.PlatformDatabaseModule
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.MultiplatformPreferences
import com.retro99.reader.ui.reader.ReaderPageTestHook
import com.retro99.hardcover.Hardcover
import com.retro99.hardcover.HardcoverBaseUrl
import com.retro99.saved.data.readwise.ReadwiseBaseUrl
import com.retro99.reader.ui.tts.OwnVoiceTestInput
import com.retro99.saved.domain.readwise.Readwise
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import org.koin.core.module.Module
import org.koin.dsl.module

const val QA_FAULTS_FILE = "qa-faults"
const val READWISE_BASE_URL_FILE = "readwise-base-url"
const val HARDCOVER_BASE_URL_FILE = "hardcover-base-url"

/**
 * Debug builds wrap preferences and every profile database in the QA fault switch, and draw the reader's test hook. Loaded after
 * the generated modules, so these definitions replace the plain ones. Release has an empty twin.
 */
fun qaFaultModules(context: Context): List<Module> {
    val faults = QaFaults(File(context.filesDir, QA_FAULTS_FILE)) { Log.w("ParrotQaFault", it) }
    return listOf(
        module {
            single<ReaderPageTestHook> { ReaderHighlightTestHook }
            single<Preferences> { FaultingPreferences(MultiplatformPreferences(get()), faults) }
            // files/readwise-base-url (run-as only) points Readwise at a local mock, e.g. http://10.0.2.2:8787.
            single<ReadwiseBaseUrl> {
                val file = File(context.filesDir, READWISE_BASE_URL_FILE)
                ReadwiseBaseUrl { file.takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null } ?: Readwise.BASE_URL }
            }
            // The test microphone for the own-voice device check: files/ownvoice/test-input.wav plays as the recording.
            // Debug source set only: release has no such class (OwnVoiceTestMicrophoneReleaseTest).
            single<OwnVoiceTestInput> {
                val clip = File(context.filesDir, "ownvoice/test-input.wav")
                OwnVoiceTestInput { clip.takeIf { it.isFile }?.let(::OwnVoiceFileMicrophone) }
            }
            // files/hardcover-base-url (run-as only) points Hardcover at scripts/hardcover-test/server.py, e.g. http://10.0.2.2:8788.
            single<HardcoverBaseUrl> {
                val file = File(context.filesDir, HARDCOVER_BASE_URL_FILE)
                HardcoverBaseUrl { file.takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null } ?: Hardcover.BASE_URL }
            }
            single<SqlDriverFactory> {
                val real = PlatformDatabaseModule().providesSqlDriverFactory(get(), get(), get())
                object : SqlDriverFactory by real {
                    override fun createDriver(userId: String): SqlDriver =
                        FaultingSqlDriver(real.createDriver(userId), faults)
                }
            }
        },
    )
}

internal class FaultingPreferences(
    private val delegate: Preferences,
    private val faults: QaFaults,
) : Preferences {
    // Parrot Cloud sync scans the keys and listens to the changes: without these it saw an empty store in debug builds.
    override fun keyNames(): Set<String> = delegate.keyNames()
    override val changes: Flow<String> get() = delegate.changes

    private fun read(key: PreferencesKey) = faults.checkPreference("prefs.read", key.name)
    private fun write(key: PreferencesKey) = faults.checkPreference("prefs.write", key.name)

    override fun getStringOrNull(key: PreferencesKey): String? {
        read(key)
        return delegate.getStringOrNull(key)
    }

    override fun putString(key: PreferencesKey, value: String) {
        write(key)
        delegate.putString(key, value)
    }

    override fun observeStringOrNull(key: PreferencesKey): Flow<String?> = flow {
        read(key)
        emitAll(delegate.observeStringOrNull(key))
    }

    override fun getBoolean(key: PreferencesKey, defaultValue: Boolean): Boolean {
        read(key)
        return delegate.getBoolean(key, defaultValue)
    }

    override fun putBoolean(key: PreferencesKey, value: Boolean) {
        write(key)
        delegate.putBoolean(key, value)
    }

    override fun observeBoolean(key: PreferencesKey, defaultValue: Boolean): Flow<Boolean> = flow {
        read(key)
        emitAll(delegate.observeBoolean(key, defaultValue))
    }

    override fun getLong(key: PreferencesKey, defaultValue: Long): Long {
        read(key)
        return delegate.getLong(key, defaultValue)
    }

    override fun putLong(key: PreferencesKey, value: Long) {
        write(key)
        delegate.putLong(key, value)
    }

    override fun remove(key: PreferencesKey) {
        write(key)
        delegate.remove(key)
    }
}

/** Queries are reads; every other statement (insert, update, delete, schema) is a write. */
internal class FaultingSqlDriver(
    private val delegate: SqlDriver,
    private val faults: QaFaults,
) : SqlDriver by delegate {
    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        faults.checkStatement("db.read", sql)
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        faults.checkStatement("db.write", sql)
        return delegate.execute(identifier, sql, parameters, binders)
    }
}
