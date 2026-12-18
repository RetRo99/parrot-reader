package com.retro99.reader.ui.tts

import com.retro99.server.dropbox.DropboxEntry
import com.retro99.server.dropbox.DropboxException
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class DropboxApiSinkTest {
    private fun file(path: String, size: Long) =
        DropboxEntry(DropboxEntry.Kind.File, "id:x", path.substringAfterLast('/'), path.lowercase(), "r", size, null)

    private fun folder(path: String) =
        DropboxEntry(DropboxEntry.Kind.Folder, "id:y", path.substringAfterLast('/'), path.lowercase(), null, null, null)

    private fun sink(
        tree: Map<String, List<DropboxEntry>> = emptyMap(),
        range: suspend (String, Long, Long) -> ByteArray = { _, _, _ -> ByteArray(0) },
        upload: suspend (String, ByteArray) -> Unit = { _, _ -> },
        remove: suspend (String) -> Unit = { },
        failList: (String) -> Exception? = { null },
        download: suspend (String, okio.BufferedSink, Long) -> Long = { _, _, _ -> 0L },
    ) = DropboxApiSink(
        listAll = { path -> failList(path)?.let { throw it }; tree[path] ?: throw DropboxException.PathNotFound() },
        readRange = range,
        upload = upload,
        remove = remove,
        download = download,
    )

    private val filePath = "/Parrot/Prepared audio/${"ab".repeat(16)}/book.json"

    private val folderPath = "/Parrot/Prepared audio/abab"

    @Test fun `files of a listed folder come back with their sizes`() = runTest {
        val result = sink(mapOf(folderPath to listOf(file("$folderPath/book.json", 12), folder("$folderPath/sub")))).list(folderPath)
        val found = assertIs<DropboxPreparedFolder.Found>(result)
        assertEquals(listOf(DropboxListedFile("$folderPath/book.json".lowercase(), 12)), found.files)
    }

    @Test fun `a folder whose parent lists without it is absent`() = runTest {
        val tree = mapOf("/Parrot/Prepared audio" to listOf(folder("/Parrot/Prepared audio/other")))
        assertEquals(DropboxPreparedFolder.Absent, sink(tree).list(folderPath))
    }

    @Test fun `a missing root folder is absent only after the first folder above it lists without it`() = runTest {
        val tree = mapOf("" to listOf(folder("/Books")), "/Parrot" to emptyList<DropboxEntry>())
        assertEquals(DropboxPreparedFolder.Absent, sink(tree).list(folderPath))
    }

    @Test fun `a path not found error when the folder is in its parent is not absent`() = runTest {
        // DropboxApi maps unknown error tags to PathNotFound; the parent still shows the folder, so it is not "no such folder".
        val tree = mapOf("/Parrot/Prepared audio" to listOf(folder(folderPath)))
        assertEquals(DropboxPreparedFolder.Unavailable, sink(tree, failList = { if (it == folderPath) DropboxException.PathNotFound() else null }).list(folderPath))
    }

    @Test fun `an unverifiable absence is unavailable`() = runTest {
        assertEquals(DropboxPreparedFolder.Unavailable, sink(emptyMap(), failList = { if (it.isNotEmpty() && it != folderPath) DropboxException.Network() else null }).list(folderPath))
    }

    @Test fun `offline and rate limits are unavailable`() = runTest {
        assertEquals(DropboxPreparedFolder.Unavailable, sink(failList = { DropboxException.Network() }).list(folderPath))
        assertEquals(DropboxPreparedFolder.Unavailable, sink(failList = { DropboxException.RateLimited(1_000) }).list(folderPath))
    }

    @Test fun `a sidecar is read by the size the listing gave and an unlisted one is unavailable`() = runTest {
        var asked: Triple<String, Long, Long>? = null
        val s = sink(mapOf(folderPath to listOf(file("$folderPath/a.json", 5))), range = { p, a, b -> asked = Triple(p, a, b); byteArrayOf(1, 2, 3, 4, 5) })
        assertEquals(DropboxSidecarRead.Unavailable, s.readSidecar("$folderPath/a.json"))
        s.list(folderPath)
        val read = assertIs<DropboxSidecarRead.Read>(s.readSidecar("$folderPath/a.json"))
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5), read.bytes)
        assertEquals(Triple("$folderPath/a.json", 0L, 4L), asked)
    }

    @Test fun `a failed sidecar read says nothing about the file`() = runTest {
        val s = sink(mapOf(folderPath to listOf(file("$folderPath/a.json", 5))), range = { _, _, _ -> throw DropboxException.PathNotFound() })
        s.list(folderPath)
        assertEquals(DropboxSidecarRead.Unavailable, s.readSidecar("$folderPath/a.json"))
    }

    @Test fun `write errors map to the sender's states`() = runTest {
        suspend fun put(error: Exception?) = sink(upload = { _, _ -> error?.let { throw it } }).put(filePath, ByteArray(1))
        assertEquals(DropboxPutResult.Ok, put(null))
        assertEquals(DropboxPutResult.Full, put(DropboxException.InsufficientSpace()))
        assertEquals(DropboxPutResult.NeedsWrite, put(DropboxException.MissingScope()))
        assertEquals(DropboxPutResult.NotConnected, put(DropboxException.ReconnectRequired()))
        assertEquals(DropboxPutResult.TooLarge, put(DropboxException.TooLarge()))
        assertEquals(DropboxPutResult.Unavailable, put(DropboxException.RateLimited(1_000)))
        assertEquals(DropboxPutResult.Unavailable, put(DropboxException.Network()))
        assertEquals(DropboxPutResult.Unavailable, put(DropboxException.WriteConflict("file")))
    }

    @Test fun `an upload that says path not found is a failure to retry and not a success`() = runTest {
        assertEquals(DropboxPutResult.Unavailable, sink(upload = { _, _ -> throw DropboxException.PathNotFound() }).put(filePath, ByteArray(1)))
    }

    @Test fun `a cancelled upload is not swallowed`() = runTest {
        assertFailsWith<CancellationException> { sink(upload = { _, _ -> throw CancellationException("stop") }).put(filePath, ByteArray(1)) }
    }

    @Test fun `a path outside the layout is refused before any request`() = runTest {
        var requests = 0
        val s = sink(upload = { _, _ -> requests++ }, remove = { requests++ })
        for (bad in listOf("/Parrot/Prepared audio", "/Parrot/Prepared audio/${"ab".repeat(16)}", "/Books/x.epub", "$folderPath/x", "/Parrot/Prepared audio/${"ab".repeat(16)}/../a.json")) {
            assertEquals(DropboxPutResult.Refused, s.put(bad, ByteArray(1)), bad)
            assertEquals(DropboxPutResult.Refused, s.delete(bad), bad)
        }
        assertEquals(0, requests)
    }

    @Test fun `a delete goes through and a file already gone is fine`() = runTest {
        val gone = mutableListOf<String>()
        assertEquals(DropboxPutResult.Ok, sink(remove = { gone += it }).delete(filePath))
        assertEquals(listOf(filePath), gone)
        assertEquals(DropboxPutResult.Ok, sink(remove = { throw DropboxException.PathNotFound() }).delete(filePath))
        assertEquals(DropboxPutResult.NeedsWrite, sink(remove = { throw DropboxException.MissingScope() }).delete(filePath))
        assertEquals(DropboxPutResult.Unavailable, sink(remove = { throw DropboxException.Network() }).delete(filePath))
    }

    @Test fun `a listing with no Dropbox server is not connected and not a retry`() = runTest {
        assertEquals(DropboxPreparedFolder.NotConnected, sink(failList = { DropboxException.ReconnectRequired() }).list(folderPath))
    }

    @Test fun `the listing carries Dropbox's content hash`() = runTest {
        val entry = DropboxEntry(DropboxEntry.Kind.File, "id:x", "a.parrotaudio", "$folderPath/a.parrotaudio", "r", 7, "HASH")
        val found = assertIs<DropboxPreparedFolder.Found>(sink(mapOf(folderPath to listOf(entry))).list(folderPath))
        assertEquals("HASH", found.files.single().contentHash)
    }

    private val archivePath = DropboxPreparedLayout.archivePath("ab".repeat(16), "c".repeat(64), "d".repeat(64))

    private fun target() = okio.FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "sink-test-${kotlin.random.Random.nextLong().toULong()}.part"

    @Test fun `a fetched archive lands in the destination file`() = runTest {
        val destination = target()
        val result = sink(download = { _, out, _ -> out.write(byteArrayOf(1, 2, 3)); 3L }).fetch(archivePath, destination, 100L)

        assertEquals(DropboxFetchResult.Ok(3), result)
        assertContentEquals(byteArrayOf(1, 2, 3), okio.FileSystem.SYSTEM.read(destination) { readByteArray() })
        okio.FileSystem.SYSTEM.delete(destination)
    }

    @Test fun `a fetch of a missing file is gone and leaves no file`() = runTest {
        val destination = target()
        assertEquals(DropboxFetchResult.Gone, sink(download = { _, _, _ -> throw DropboxException.PathNotFound() }).fetch(archivePath, destination, 100L))
        assertEquals(false, okio.FileSystem.SYSTEM.exists(destination))
    }

    @Test fun `a fetch cut by the network is unavailable and leaves no file`() = runTest {
        val destination = target()
        val result = sink(download = { _, out, _ -> out.write(byteArrayOf(9)); throw DropboxException.Network() }).fetch(archivePath, destination, 100L)
        assertEquals(DropboxFetchResult.Unavailable, result)
        assertEquals(false, okio.FileSystem.SYSTEM.exists(destination))
    }

    @Test fun `a fetch with no sign in is not connected`() = runTest {
        assertEquals(DropboxFetchResult.NotConnected, sink(download = { _, _, _ -> throw DropboxException.ReconnectRequired() }).fetch(archivePath, target(), 100L))
    }

    @Test fun `a fetch outside the layout asks Dropbox for nothing`() = runTest {
        var asked = false
        val result = sink(download = { _, _, _ -> asked = true; 0L }).fetch("/Books/mine.epub", target(), 100L)
        assertEquals(DropboxFetchResult.Unavailable, result)
        assertEquals(false, asked)
    }

    @Test fun `a response past the limit is too large and leaves no file`() = runTest {
        val destination = target()
        val result = sink(download = { _, out, _ -> out.write(ByteArray(50)); throw DropboxException.TooLarge() }).fetch(archivePath, destination, 40L)
        assertEquals(DropboxFetchResult.TooLarge, result)
        assertEquals(false, okio.FileSystem.SYSTEM.exists(destination))
    }

    @Test fun `the limit is handed to the download`() = runTest {
        var seen = -1L
        sink(download = { _, _, max -> seen = max; 0L }).fetch(archivePath, target(), 1234L)
        assertEquals(1234L, seen)
    }
}
