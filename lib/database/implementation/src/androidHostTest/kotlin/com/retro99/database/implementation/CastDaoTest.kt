package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastQuoteEntity
import com.retro99.database.implementation.dao.cast.CastSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** [CastSqlDelightDao]: what the cast job writes and what a user correction must never lose. */
class CastDaoTest {
    private fun <T> withDao(block: suspend (CastSqlDelightDao) -> T): T {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        val manager = DatabaseManager(
            userRegistry = NoProfiles,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        return try {
            runBlocking { manager.withProfile(UserRegistry.DEFAULT_USER_ID) { block(CastSqlDelightDao(manager)) } }
        } finally {
            runBlocking { manager.close() }
            driver.close()
        }
    }

    private fun person(id: Long, name: String, voice: String? = null, locked: Boolean = false) =
        CastCharacterEntity(id, name, setOf(name, name.substringAfterLast(' ')), "Female", null, voice, locked)

    @Test fun `characters round trip with their aliases`() = withDao { dao ->
        dao.saveCharacters("b", listOf(person(1, "Elizabeth Bennet", "kokoro:1")))
        val back = dao.characters("b").single()
        assertEquals(setOf("Elizabeth Bennet", "Bennet"), back.aliases)
        assertEquals("kokoro:1", back.voiceId)
        assertEquals(emptyList(), dao.characters("other"))
    }

    @Test fun `a rerun keeps a voice the user locked and replaces an assigned one`() = withDao { dao ->
        dao.saveCharacters("b", listOf(person(1, "Elizabeth", "kokoro:1"), person(2, "Jane", "kokoro:2")))
        dao.setVoice("b", 1, "kokoro:9", locked = true)
        dao.saveCharacters("b", listOf(person(1, "Elizabeth", "kokoro:3"), person(2, "Jane", "kokoro:4")))
        val byId = dao.characters("b").associateBy { it.id }
        assertEquals("kokoro:9", byId.getValue(1).voiceId)
        assertEquals(true, byId.getValue(1).voiceLocked)
        assertEquals("kokoro:4", byId.getValue(2).voiceId)
    }

    @Test fun `a chapter rerun replaces the job's quotes and keeps the user's`() = withDao { dao ->
        dao.saveChapter("b", "c1", listOf(CastQuoteEntity(10, 30, 1, 0.9, "rules"), CastQuoteEntity(40, 60, null, 0.0, "rules")), 1)
        dao.correctQuote("b", "c1", CastQuoteEntity(10, 30, 2, 1.0, "user"))
        dao.saveChapter("b", "c1", listOf(CastQuoteEntity(10, 30, 1, 0.9, "rules"), CastQuoteEntity(70, 90, 1, 0.9, "rules")), 5)
        val quotes = dao.quotes("b", "c1")
        assertEquals(listOf(10, 70), quotes.map { it.start })
        assertEquals(2L, quotes.first().characterId)
        assertEquals("user", quotes.first().source)
        assertEquals(5, dao.doneChapters("b").getValue("c1"))
    }

    @Test fun `quote counts are per character and leave out unvoiced quotes`() = withDao { dao ->
        dao.saveChapter("b", "c1", listOf(CastQuoteEntity(0, 4, 1, 0.9, "rules"), CastQuoteEntity(5, 9, 1, 0.9, "rules"), CastQuoteEntity(10, 14, 2, 0.9, "rules"), CastQuoteEntity(15, 19, null, 0.0, "rules")), 1)
        dao.saveChapter("b", "c2", listOf(CastQuoteEntity(0, 4, 2, 0.9, "rules")), 1)
        assertEquals(mapOf(1L to 2, 2L to 2), dao.quoteCounts("b"))
    }

    @Test fun `a correction raises the chapter revision by one`() = withDao { dao ->
        dao.saveChapter("b", "c1", emptyList(), 3)
        dao.correctQuote("b", "c1", CastQuoteEntity(1, 5, null, 1.0, "user"))
        assertEquals(4, dao.doneChapters("b").getValue("c1"))
        assertNull(dao.quotes("b", "c1").single().characterId)
    }

    @Test fun `clearing one book leaves the others and clearing all leaves nothing`() = withDao { dao ->
        for (book in listOf("a", "b")) {
            dao.saveCharacters(book, listOf(person(1, "X")))
            dao.saveChapter(book, "c", listOf(CastQuoteEntity(0, 4, 1, 0.9, "rules")), 1)
        }
        dao.clearBook("a")
        assertEquals(0, dao.characters("a").size + dao.quotes("a", "c").size + dao.doneChapters("a").size)
        assertEquals(1, dao.characters("b").size)
        dao.clearAllData()
        assertEquals(0, dao.characters("b").size + dao.quotes("b", "c").size + dao.doneChapters("b").size)
    }

    @Test fun `reopening the chapters forgets which are done and keeps the user's quotes and the people`() = withDao { dao ->
        dao.saveCharacters("b", listOf(person(1, "Elizabeth")))
        dao.saveChapter("b", "c", listOf(CastQuoteEntity(0, 5, 1, 0.9, "rules")), 1)
        dao.correctQuote("b", "c", CastQuoteEntity(10, 15, 1, 1.0, "user"))
        dao.reopenChapters("b")
        assertEquals(emptyMap(), dao.doneChapters("b"))
        assertEquals(1, dao.characters("b").size)
        assertEquals(listOf("user"), dao.quotes("b", "c").filter { it.start == 10 }.map { it.source })
    }

    private object NoProfiles : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Not used")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String? = null
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = false
        override fun isProfileActive(): Boolean = false
    }
}
