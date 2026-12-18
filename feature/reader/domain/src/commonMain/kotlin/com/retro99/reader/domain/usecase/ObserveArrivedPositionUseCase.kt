package com.retro99.reader.domain.usecase

import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.reader.domain.model.ConflictDecision
import com.retro99.reader.domain.model.conflictDecision
import com.retro99.reader.domain.model.isSameReadingPlaceAs
import com.retro99.reader.domain.model.toPositionDomainModel
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.server.api.InstallationDeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Positions that reach this device while a screen has the book open (docs/position-ask-backward-spec.md,
 * "A book already open"): the stored cloud copy, kept when the position is further behind or the rule
 * asks, and the local row when a clean download further ahead replaced it. Only what arrives after the
 * screen subscribed; what was there at open is the open decision's. This device's own uploads coming
 * back are dropped.
 */
@Factory
class ObserveArrivedPositionUseCase(
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val installationDeviceIdentity: InstallationDeviceIdentity,
) {
    operator fun invoke(
        serverId: String,
        bookUuid: String,
        afterInitialPositions: (suspend () -> Unit)? = null,
    ): Flow<PositionDomainModel> = channelFlow {
        val remoteReady = CompletableDeferred<Unit>()
        val localReady = CompletableDeferred<Unit>()
        if (afterInitialPositions != null) launch {
            // A fast sync result must arrive after both observers have seen their starting rows.
            remoteReady.await()
            localReady.await()
            afterInitialPositions()
        }
        merge(
            positionDatabase.observeRemotePositionByBookUuid(bookUuid)
                .distinctUntilChanged().onEach { remoteReady.complete(Unit) }.drop(1).filterNotNull(),
            positionDatabase.observePositionByBookUuid(bookUuid)
                .distinctUntilChanged().onEach { localReady.complete(Unit) }.drop(1).filterNotNull()
                .filter { it.origin == PositionEntity.ORIGIN_REMOTE },
        ).collect { send(it) }
    }
        .map { it.toPositionDomainModel(serverId) }
        .filter { it.sourceDeviceId == null || it.sourceDeviceId != installationDeviceIdentity.getOrCreate().id }
        // A newer cloud revision of the same value is not a new arrival.
        .distinctUntilChanged { a, b ->
            a.isSameReadingPlaceAs(b) && a.timestamp == b.timestamp && a.observedAt == b.observedAt
        }

    /** A write may be rejected by an arrival that the screen ignored while the choice was pending. */
    suspend fun latestArrival(serverId: String, bookUuid: String): PositionDomainModel? = try {
        val row = positionDatabase.getRemotePositionByBookUuid(bookUuid)
            ?: positionDatabase.getPositionByBookUuid(bookUuid)?.takeIf { it.origin == PositionEntity.ORIGIN_REMOTE }
        row?.toPositionDomainModel(serverId)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** [candidates] with the stored row's current generation, so a choice made after more reading still applies. */
    suspend fun withCurrentGeneration(candidates: ReadingProgressResult.Conflict): ReadingProgressResult.Conflict? {
        val stored = positionDatabase.getPositionByBookUuid(candidates.localPosition.bookUuid) ?: return null
        return candidates.copy(localPosition = candidates.localPosition.copy(localGeneration = stored.localGeneration))
    }
}

/** The bar's candidates for an arrival; null when [arrived] is the same place as [current]. */
fun arrivalConflict(current: PositionDomainModel, arrived: PositionDomainModel): ReadingProgressResult.Conflict? {
    val decision = conflictDecision(current, arrived)
    return if (decision is ConflictDecision.Silence) null else ReadingProgressResult.Conflict(current, arrived, decision)
}
