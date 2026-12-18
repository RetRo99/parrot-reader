package com.retro99.parrot.di

import com.retro99.books.domain.ShelvesRepository
import com.retro99.books.domain.usecase.ShelvesUseCase
import kotlin.test.Test
import kotlin.test.assertSame

/** The shelves resolve from the generated graph (a self-binding use case once crashed the app at start). */
class ShelvesWiringTest {

    @Test
    fun `the library and Add to shelf get the same shelves`() = RealAppGraph().use { graph ->
        assertSame(graph.koin.get<ShelvesRepository>(), graph.koin.get<ShelvesUseCase>().repository)
    }
}
