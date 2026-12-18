package com.retro99.parrot.di

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.usecase.GetUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.SaveUserPreferenceUseCase
import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The sentence place read aloud keeps (RA-12) goes through the two preference use cases that
 * AndroidTtsController takes as plain constructor parameters (no defaults, so the generated
 * wiring must supply them). The real graph gives both, and a place saved is the place read back.
 */
class ReadAloudSentencePlaceWiringTest {

    @Test
    fun `the real graph keeps and returns a book's read aloud place`() =
        RealAppGraph().use { graph ->
            val save = graph.koin.get<SaveUserPreferenceUseCase>()
            val get = graph.koin.get<GetUserPreferenceUseCase>()
            val key = PreferencesKey.ReadAloudSentencePlace("server-1", "book-1")
            assertNull(get<ReadAloudSentencePlace>(key))

            val place = ReadAloudSentencePlace(href = "OEBPS/c2.xhtml", elementId = "parrot-sentence-15", closed = true)
            save(key, place)

            assertEquals(place, get<ReadAloudSentencePlace>(key))
            assertNull(get<ReadAloudSentencePlace>(PreferencesKey.ReadAloudSentencePlace("server-1", "book-2")))
        }
}
