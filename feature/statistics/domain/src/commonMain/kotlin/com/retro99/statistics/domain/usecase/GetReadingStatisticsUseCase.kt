package com.retro99.statistics.domain.usecase

import com.retro99.base.result.AppResult
import com.retro99.statistics.domain.StatisticsRepository
import com.retro99.statistics.domain.model.ReadingStatisticsDomainModel
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/** The dashboard's all-time session and book counts. */
@Factory
class GetReadingStatisticsUseCase(
    @Provided private val repository: StatisticsRepository,
) {
    suspend operator fun invoke(): AppResult<ReadingStatisticsDomainModel> = repository.getReadingTotals()
}
