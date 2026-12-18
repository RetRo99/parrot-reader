package com.retro99.books.domain.usecase

import com.retro99.books.domain.ShelvesRepository
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/** Hands [ShelvesRepository] to screens that take it from Koin directly ("Add to shelf"). Not a [ShelvesRepository] itself: Koin would bind it as one and resolve it from itself. */
@Factory
class ShelvesUseCase(
    @Provided val repository: ShelvesRepository,
)
