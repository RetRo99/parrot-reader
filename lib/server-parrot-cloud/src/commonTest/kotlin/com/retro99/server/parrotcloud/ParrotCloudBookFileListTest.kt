package com.retro99.server.parrotcloud

import com.retro99.books.domain.CloudBookFileRecord
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ParrotCloudBookFileListTest {
    @Test
    fun `fresh cloud book file row maps to a transfer record`() {
        val row = Json.decodeFromString<ParrotCloudBookFileRow>(
            """{"id":"fresh-file","media_type":"tts_prepared_audio","relative_path":"tts-prepared/chapter/settings.zip","file_name":"chapter.zip","status":"available","size_bytes":123,"content_hash":"hash","content_hash_algorithm":"sha-256-v1","revision":4}""",
        )

        assertEquals(
            CloudBookFileRecord(
                cloudBookFileId = "fresh-file",
                mediaType = "tts_prepared_audio",
                relativePath = "tts-prepared/chapter/settings.zip",
                fileName = "chapter.zip",
                status = "available",
                sizeBytes = 123,
                contentHash = "hash",
                contentHashAlgorithm = "sha-256-v1",
                remoteRevision = 4,
            ),
            row.toRecord(),
        )
    }
}
