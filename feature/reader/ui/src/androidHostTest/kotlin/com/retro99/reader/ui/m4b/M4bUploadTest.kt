package com.retro99.reader.ui.m4b

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.retro99.books.domain.audiobook.AudiobookFailure
import com.retro99.server.api.AudiobookshelfBookUploader
import com.retro99.server.api.AudiobookshelfUploadFailure
import com.retro99.server.api.AudiobookshelfUploadFile
import com.retro99.server.api.AudiobookshelfUploadFolder
import com.retro99.server.api.DetailsEditPermission
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class M4bUploadTest {
    private val folder = AudiobookshelfUploadFolder("lib", "fold", "/audiobooks")

    private class Fake(
        val permission: DetailsEditPermission,
        val answer: AudiobookshelfUploadFailure? = null,
    ) : AudiobookshelfBookUploader {
        var uploaded: Triple<String, List<String>, AudiobookshelfUploadFile>? = null
        var folderSeen: AudiobookshelfUploadFolder? = null
        override suspend fun uploadFolder(serverId: String): Result<AudiobookshelfUploadFolder, AudiobookshelfUploadFailure> = error("unused")
        override fun relPath(title: String, authors: List<String>) = error("unused")
        override suspend fun folderExists(serverId: String, folder: AudiobookshelfUploadFolder, relPath: String): Result<Boolean, AudiobookshelfUploadFailure> = Ok(false)
        override suspend fun upload(serverId: String, folder: AudiobookshelfUploadFolder, title: String, authors: List<String>, file: AudiobookshelfUploadFile, maxBodyBytes: Long?, onProgress: suspend (Long) -> Unit): AudiobookshelfUploadFailure? {
            uploaded = Triple(title, authors, file); folderSeen = folder; return answer
        }
        override suspend fun findItem(serverId: String, libraryId: String, folderId: String, relPath: String): Result<String?, AudiobookshelfUploadFailure> = Ok(null)
        override suspend fun addPermission(serverId: String) = permission
    }

    @Test
    fun `a missing upload permission refuses and nothing is sent`() = runTest {
        val uploader = Fake(DetailsEditPermission.Missing)
        assertEquals(AudiobookFailure.NoUploadPermission, uploadM4b(uploader, "s", folder, "T", listOf("A"), "/x.m4b") {})
        assertNull(uploader.uploaded)
    }

    @Test
    fun `an allowed upload sends the m4b into the picked folder under the title`() = runTest {
        val uploader = Fake(DetailsEditPermission.Allowed)
        assertNull(uploadM4b(uploader, "s", folder, "Dracula: A Tale", listOf("Bram Stoker"), "/data/x.m4b") {})
        assertEquals(folder, uploader.folderSeen)
        assertEquals(Triple("Dracula: A Tale", listOf("Bram Stoker"), AudiobookshelfUploadFile("/data/x.m4b", "Dracula A Tale.m4b")), uploader.uploaded)
    }

    @Test
    fun `a 403 at the end and an offline server are told apart`() = runTest {
        assertEquals(AudiobookFailure.NoUploadPermission, uploadM4b(Fake(DetailsEditPermission.Unknown, AudiobookshelfUploadFailure.NoPermission), "s", folder, "T", emptyList(), "/x") {})
        assertEquals(AudiobookFailure.ServerUnreachable, uploadM4b(Fake(DetailsEditPermission.Unknown, AudiobookshelfUploadFailure.Offline), "s", folder, "T", emptyList(), "/x") {})
        assertEquals(AudiobookFailure.Failed, uploadM4b(Fake(DetailsEditPermission.Unknown, AudiobookshelfUploadFailure.Failed), "s", folder, "T", emptyList(), "/x") {})
    }
}
