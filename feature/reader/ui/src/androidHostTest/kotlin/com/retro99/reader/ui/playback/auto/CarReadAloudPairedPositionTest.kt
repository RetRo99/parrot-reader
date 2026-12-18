package com.retro99.reader.ui.playback.auto

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.database.api.DatabaseExecutor
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.SqlDriverFactory
import com.retro99.database.implementation.di.DatabaseModule
import com.retro99.reader.domain.model.toServerPosition
import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import com.retro99.server.implementation.source.ServerPositionLocalDataSource
import com.retro99.user.api.UserRegistry
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.koin.core.module.Module
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CarReadAloudPairedPositionTest {
    @Test
    fun `car speech and native audiobook keep independent reading and listening places in SQLite`() = runBlocking {
        val registry = mockk<UserRegistry>(relaxed = true) {
            every { getActiveProfileId() } returns "profile"
            every { getActiveProfileIdOrDefault() } returns "profile"
        }
        // The same generated Koin database bindings the app uses, with an in-memory JDBC driver.
        val type = DatabaseModule::class.java
        val generated = type.name.split('.').joinToString("") { it.replaceFirstChar(Char::uppercaseChar) } + "ModuleKt"
        val storage = Class.forName("${type.packageName}.$generated").getMethod("module", type).invoke(null, DatabaseModule()) as Module
        val app = koinApplication {
            modules(storage, module {
                single<UserRegistry> { registry }
                single<SqlDriverFactory> {
                    object : SqlDriverFactory {
                        override fun createDriver(userId: String): SqlDriver =
                            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) }
                        override fun deleteUserDatabase(userId: String) = false
                    }
                }
            })
        }
        val manager = app.koin.get<DatabaseManager>()
        try {
            manager.withProfile("profile") {
                val books = app.koin.get<LibraryBooksDatabase>()
                val positions = app.koin.get<PositionDatabase>()
                val db = ServerPositionLocalDataSource(positions, object : DatabaseExecutor {
                    override suspend fun <T> executeDatabaseOperation(reportException: Boolean, operation: suspend () -> T): AppResult<T> = Ok(operation())
                }, books, mockk(relaxed = true))
                val book = "two-formats"
                books.upsertLibraryBook(LibraryBookEntity(libraryBookId = book, title = "Two formats", addedAt = "2026-12-03"))
                val text = carReadingPosition(LOCAL_SERVER_ID, book, ReadAloudSentencePlace("OEBPS/c2.xhtml", "s4", savedAtMs = 20),
                    "Chapter Two", 5, 0.4, 0.28).toServerPosition()
                val native = text.copy(locatorHref = null, locatorType = null, locatorTitle = null, progression = null,
                    chapterIndex = 3, audioTimestampMs = 44_000, bookTimeMs = 244_000, totalDurationMs = 900_000, totalChapters = 8)
                assertTrue(db.savePosition(native).isOk)
                assertTrue(db.savePosition(text).isOk)
                val afterSpeech = requireNotNull(positions.getPositionByBookUuid(book))
                assertEquals(3 to 44_000L, afterSpeech.chapterIndex to afterSpeech.audioTimestampMs)
                assertEquals(244_000L to 900_000L, afterSpeech.bookTimeMs to afterSpeech.totalDurationMs)
                assertEquals("OEBPS/c2.xhtml" to 0.4, afterSpeech.locatorHref to afterSpeech.progression)
                assertTrue(db.savePosition(native.copy(chapterIndex = 4, audioTimestampMs = 8_000, bookTimeMs = 308_000)).isOk)
                val afterListening = requireNotNull(positions.getPositionByBookUuid(book))
                assertEquals("OEBPS/c2.xhtml" to 0.4, afterListening.locatorHref to afterListening.progression)
                assertEquals(4 to 8_000L, afterListening.chapterIndex to afterListening.audioTimestampMs)

                val readFirst = "text-first"
                books.upsertLibraryBook(LibraryBookEntity(libraryBookId = readFirst, title = "Text first", addedAt = "2026-12-03"))
                assertTrue(db.savePosition(text.copy(bookUuid = readFirst)).isOk)
                assertTrue(db.savePosition(native.copy(bookUuid = readFirst)).isOk)
                val firstListen = requireNotNull(positions.getPositionByBookUuid(readFirst))
                assertEquals("OEBPS/c2.xhtml" to 0.4, firstListen.locatorHref to firstListen.progression)
                assertEquals(3 to 44_000L, firstListen.chapterIndex to firstListen.audioTimestampMs)
            }
        } finally {
            manager.close()
            app.close()
        }
    }
}
