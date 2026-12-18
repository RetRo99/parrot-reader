package com.retro99.database.implementation.dao.library

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOne
import com.retro99.database.api.library.LibrarySummary
import com.retro99.database.api.library.LibrarySummaryDatabase
import com.retro99.database.implementation.DatabaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

internal class LibrarySummarySqlDelightDao(
    private val databaseManager: DatabaseManager,
) : LibrarySummaryDatabase {

    override fun observeLibrarySummary(): Flow<LibrarySummary> = combine(
        databaseManager.observe { librarySummaryQueries.libraryBookCount().asFlow().mapToOne(Dispatchers.IO) },
        databaseManager.observe { librarySummaryQueries.libraryMediaTypes().asFlow().mapToList(Dispatchers.IO) },
    ) { count, mediaTypes ->
        LibrarySummary(bookCount = count.toInt(), mediaTypes = mediaTypes.toSet())
    }
}
