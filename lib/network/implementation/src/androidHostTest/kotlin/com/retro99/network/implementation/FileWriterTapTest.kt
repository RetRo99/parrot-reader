package com.retro99.network.implementation

import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import retro99.network.api.DownloadTap
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The writer shows its tap every byte it puts on disk, in order, and tells it when a file starts over. */
class FileWriterTapTest {

    private class Recording : DownloadTap {
        val seen = ByteArrayOutputStream()
        var begins = 0
        override fun begin() {
            begins++
            seen.reset()
        }

        override fun write(buffer: ByteArray, length: Int) = seen.write(buffer, 0, length)
    }

    private val dir: File = Files.createTempDirectory("writer").toFile().apply { deleteOnExit() }

    // Bigger than the writer's 256 KB buffer, so the file arrives in more than one piece.
    private val body = ByteArray(700_000) { (it * 31 + 7).toByte() }

    @Test
    fun `every byte written reaches the tap in order`() = runTest {
        val tap = Recording()
        val file = File(dir, "plain")

        writeChannelToFile(ByteReadChannel(body), file.path, tap)

        assertContentEquals(body, file.readBytes())
        assertContentEquals(body, tap.seen.toByteArray())
        assertEquals(1, tap.begins)
    }

    @Test
    fun `a download with progress feeds the tap too`() = runTest {
        val tap = Recording()
        val file = File(dir, "progress")

        writeChannelToFileWithProgress(ByteReadChannel(body), file.path, body.size.toLong(), { _, _ -> }, tap)

        assertContentEquals(body, tap.seen.toByteArray())
        assertEquals(body.size.toLong(), file.length())
    }

    @Test
    fun `a file started again tells the tap so it can start over`() = runTest {
        val tap = Recording()
        val file = File(dir, "retry")
        writeChannelToFile(ByteReadChannel(body.copyOf(1000)), file.path, tap)

        writeChannelToFile(ByteReadChannel(body), file.path, tap)

        assertEquals(2, tap.begins)
        assertContentEquals(body, tap.seen.toByteArray())
    }

    @Test
    fun `no tap writes the same file`() = runTest {
        val file = File(dir, "untapped")
        writeChannelToFile(ByteReadChannel(body), file.path)
        assertContentEquals(body, file.readBytes())
    }
}
