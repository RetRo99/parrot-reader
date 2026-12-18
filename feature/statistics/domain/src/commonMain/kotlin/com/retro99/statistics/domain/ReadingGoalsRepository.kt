package com.retro99.statistics.domain

import com.retro99.base.result.CompletableResult
import com.retro99.statistics.domain.model.ReadingGoals
import kotlinx.coroutines.flow.Flow

/** Reading goals, kept with the settings that sync through Parrot Cloud. */
interface ReadingGoalsRepository {
    fun observeGoals(): Flow<ReadingGoals>

    suspend fun saveGoals(goals: ReadingGoals): CompletableResult
}
