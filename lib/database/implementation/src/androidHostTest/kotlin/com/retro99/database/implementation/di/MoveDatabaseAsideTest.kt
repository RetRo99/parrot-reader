package com.retro99.database.implementation.di

import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Review 4.4: only the main file was moved aside, so the commits still in its -wal were lost. */
class MoveDatabaseAsideTest {
    private val folder = Files.createTempDirectory("aside").toFile()
    private val database = File(folder, "parrot_user.db")

    @Test
    fun theCopyMovedAsideKeepsTheCommitsStillInItsWal() {
        // What a killed process leaves: the table in the main file, its last row only in the -wal.
        val live = Files.createTempDirectory("live").toFile()
        DriverManager.getConnection("jdbc:sqlite:" + File(live, database.name)).use { connection ->
            connection.createStatement().use {
                it.execute("PRAGMA journal_mode=WAL")
                it.execute("PRAGMA wal_autocheckpoint=0")
                it.execute("CREATE TABLE positions(book TEXT)")
                it.execute("PRAGMA wal_checkpoint(TRUNCATE)")
                it.execute("INSERT INTO positions VALUES ('b')")
            }
            live.listFiles()!!.forEach { it.copyTo(File(folder, it.name)) }
        }
        assertTrue(File(folder, database.name + "-wal").length() > 0)

        val aside = File(moveDatabaseAside(database)!!)

        assertFalse(File(folder, database.name + "-wal").exists())
        DriverManager.getConnection("jdbc:sqlite:$aside").use { connection ->
            connection.createStatement().use {
                it.executeQuery("SELECT COUNT(*) FROM positions").use { rows -> assertEquals(1, rows.getInt(1)) }
            }
        }
    }

    @Test
    fun theThreeNewestCopiesAreKeptWithTheirSideFiles() {
        val older = listOf("20260101-000000-000", "20260102-000000-000", "20260103-000000-000").map { stamp ->
            File(folder, "${database.name}.recovery-$stamp").also {
                it.writeText("old")
                File(folder, it.name + "-wal").writeText("old wal")
            }
        }
        database.writeText("current")

        val aside = File(moveDatabaseAside(database)!!)

        val expected = older.drop(1).flatMap { listOf(it.name, it.name + "-wal") } + aside.name
        assertEquals(expected.sorted(), folder.list()!!.sorted())
    }
}
