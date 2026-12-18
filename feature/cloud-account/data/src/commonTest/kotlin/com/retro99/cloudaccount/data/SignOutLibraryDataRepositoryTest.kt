package com.retro99.cloudaccount.data

import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.library.DeviceFileEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class SignOutLibraryDataRepositoryTest {
    @Test
    fun `only copies with an identical available cloud file are safe`() {
        val device = listOf(
            device("in-cloud", hash = "h1"),
            device("local-only", hash = "h2"),
            device("changed-since-upload", hash = "new"),
            device("no-hash", hash = null),
        )
        val cloud = listOf(
            cloud("in-cloud", hash = "h1"),
            cloud("changed-since-upload", hash = "old"),
            cloud("no-hash", hash = "h4"),
        )

        val (safe, kept) = splitCopiesBySafety(device, cloud)

        assertEquals(listOf("in-cloud"), safe.map { it.libraryBookId })
        assertEquals(setOf("local-only", "changed-since-upload", "no-hash"), kept.map { it.libraryBookId }.toSet())
    }

    @Test
    fun `an upload still pending or a deleted cloud file does not make a copy safe`() {
        val device = listOf(device("a", hash = "h"), device("b", hash = "h"))
        val cloud = listOf(cloud("a", hash = "h", status = "pending"), cloud("b", hash = "h", status = "deleted"))

        assertEquals(emptyList(), splitCopiesBySafety(device, cloud).first)
    }

    @Test
    fun `audiobook folders always stay`() {
        val device = listOf(device("a", hash = "h", mediaType = "audiobook"))
        val cloud = listOf(cloud("a", hash = "h", mediaType = "audiobook"))

        assertEquals(emptyList(), splitCopiesBySafety(device, cloud).first)
    }

    @Test
    fun `web keeps EPUBs whose prepared audio goes with them but still removes other formats`() {
        val device = listOf(device("a", hash = "h"), device("b", hash = "h", mediaType = "pdf"))
        val cloud = listOf(cloud("a", hash = "h"), cloud("b", hash = "h", mediaType = "pdf"))

        val (safe, kept) = splitCopiesBySafety(device, cloud, ebookRemovalForgetsPreparedAudio = true)

        assertEquals(listOf("b"), safe.map { it.libraryBookId })
        assertEquals(listOf("a"), kept.map { it.libraryBookId })
    }

    private fun device(id: String, hash: String?, mediaType: String = "ebook") = DeviceFileEntity(
        libraryBookId = id,
        mediaType = mediaType,
        filePath = "/books/$id",
        fileSize = 1,
        contentHash = hash,
        contentHashAlgorithm = "sha256",
        origin = DeviceFileEntity.ORIGIN_IMPORT,
        addedAt = "2026-11-01T00:00:00Z",
    )

    private fun cloud(id: String, hash: String, status: String = "available", mediaType: String = "ebook") =
        CloudBookFileEntity(
            libraryBookId = id,
            cloudBookFileId = "cloud-$id",
            mediaType = mediaType,
            relativePath = "",
            fileName = "$id.epub",
            status = status,
            sizeBytes = 1,
            contentHash = hash,
            contentHashAlgorithm = "sha256",
            remoteRevision = 1,
            updatedAt = "2026-11-01T00:00:00Z",
        )
}
