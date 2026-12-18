package com.retro99.server.audiobookshelf

import com.retro99.server.audiobookshelf.model.AudiobookshelfLoginResponse
import com.retro99.server.audiobookshelf.model.AudiobookshelfUserApiModel
import kotlin.test.Test
import kotlin.test.assertEquals

class AudiobookshelfInstanceIdsTest {

    private fun response(userId: String, libraryId: String?) = AudiobookshelfLoginResponse(
        user = AudiobookshelfUserApiModel(id = userId, username = "demo", token = "token"),
        userDefaultLibraryId = libraryId,
    )

    @Test
    fun `user and default library ids identify the installation`() {
        assertEquals(
            listOf("5d2a1f0e-7c3b-4e8a-9f61-0b2c3d4e5f60", "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d"),
            response("5d2a1f0e-7c3b-4e8a-9f61-0b2c3d4e5f60", "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d").instanceIds(),
        )
    }

    @Test
    fun `short legacy ids that every old installation shares are left out`() {
        assertEquals(emptyList(), response("root", "main").instanceIds())
        assertEquals(listOf("5d2a1f0e-7c3b-4e8a-9f61-0b2c3d4e5f60"), response("5d2a1f0e-7c3b-4e8a-9f61-0b2c3d4e5f60", null).instanceIds())
    }
}
