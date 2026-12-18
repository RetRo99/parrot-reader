package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0559 round 2: one statement drops a file state unless it is AVAILABLE at that moment. */
class CloudBookFileStateConditionalDeleteTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: AppDatabase

    @BeforeTest fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
    }

    @AfterTest fun tearDown() = driver.close()

    @Test fun `an available state is kept and any other state goes`() {
        state("book", "readaloud", "available")
        state("book", "epub", "upload_pending")

        database.cloudBookFileStateQueries.deleteCloudBookFileStateUnlessStatus("book", "readaloud", "", "available")
        database.cloudBookFileStateQueries.deleteCloudBookFileStateUnlessStatus("book", "epub", "", "available")

        assertEquals(listOf("readaloud"), database.cloudBookFileStateQueries.getCloudBookFileStates("book").executeAsList().map { it.media_type })
    }

    private fun state(book: String, mediaType: String, status: String) {
        database.cloudBookFileStateQueries.upsertCloudBookFileState(
            book, "$book-$mediaType", mediaType, "", "f", status, 1, "h", "sha256", 1, "t",
        )
    }
}
