package com.retro99.reader.ui.tts

import com.retro99.database.api.library.DeviceFileEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class TtsPreparationBookFilePathTest {
    @Test fun `a downloaded library ebook is a preparation source when reader cache is empty`() {
        val downloaded = DeviceFileEntity(
            libraryBookId = "book",
            mediaType = "ebook",
            filePath = "/files/library/book_ebook.epub",
            fileSize = 1,
            contentHash = null,
            contentHashAlgorithm = null,
            origin = DeviceFileEntity.ORIGIN_CLOUD_DOWNLOAD,
            addedAt = "now",
        )

        assertEquals("/files/library/book_ebook.epub", preparationBookFilePath(null, listOf(downloaded)))
        assertEquals("/reader-cache/book.epub", preparationBookFilePath("/reader-cache/book.epub", listOf(downloaded)))
    }
}
