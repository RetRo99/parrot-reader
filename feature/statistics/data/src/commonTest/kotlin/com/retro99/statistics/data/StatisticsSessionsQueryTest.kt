package com.retro99.statistics.data

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.statistics.data.source.StatisticsLocalSource
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.ReadingStatisticsDomainModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class StatisticsSessionsQueryTest {

    private val session = ReadingSessionDomainModel(
        id = 1, bookUuid = "a", bookTitle = "A", bookType = BookType.EBOOK,
        startTime = 1L, endTime = 60_001L, durationMs = 60_000L, pagesRead = null,
        startProgression = null, endProgression = null, readingSpeedWpm = 0,
    )

    private class GatedSource(private val sessions: List<ReadingSessionDomainModel>) :
        StatisticsLocalSource by FakeStatisticsLocalSource() {
        var queries = 0
        var gate = CompletableDeferred<Unit>()
        val writeGate = CompletableDeferred<Unit>()
        override suspend fun insertSession(session: ReadingSessionDomainModel): CompletableResult {
            writeGate.await()
            return Ok(Unit)
        }
        override suspend fun getAllSessions(): AppResult<List<ReadingSessionDomainModel>> {
            queries++
            gate.await()
            return Ok(sessions)
        }
    }

    @Test
    fun `the screen totals and overview loading together read the sessions once`() = runTest {
        val source = GatedSource(listOf(session))
        val repository = StatisticsDataRepository(source)

        val totals = async { repository.getReadingTotals() }
        val overview = async { repository.getAllSessions() }
        runCurrent()
        source.gate.complete(Unit)

        assertEquals(Ok(ReadingStatisticsDomainModel(totalSessions = 1, totalBooksRead = 1)), totals.await())
        assertEquals(Ok(listOf(session)), overview.await())
        assertEquals(1, source.queries)
    }

    @Test
    fun `a later load reads the sessions again`() = runTest {
        val source = GatedSource(listOf(session))
        source.gate.complete(Unit)
        val repository = StatisticsDataRepository(source)

        repository.getAllSessions()
        repository.getReadingTotals()

        assertEquals(2, source.queries)
    }

    @Test
    fun `a load started during a save is not reused after the save`() = runTest {
        val source = GatedSource(listOf(session))
        val repository = StatisticsDataRepository(source)

        // Given: a load starts while a save is still writing.
        val save = async { repository.saveReadingSession(session) }
        runCurrent()
        val during = async { repository.getAllSessions() }
        runCurrent()
        source.writeGate.complete(Unit)
        save.await()

        // When
        val after = async { repository.getAllSessions() }
        runCurrent()
        source.gate.complete(Unit)
        during.await()
        after.await()

        // Then
        assertEquals(2, source.queries)
    }
}
