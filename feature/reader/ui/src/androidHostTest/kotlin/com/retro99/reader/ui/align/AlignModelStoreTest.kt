package com.retro99.reader.ui.align

import com.retro99.packs.PackFile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlignModelStoreTest {

    private val model = ByteArray(300_000) { (it * 7).toByte() }
    private val tokens = "<blk> 0\nab 1\n".toByteArray()
    private fun sha(bytes: ByteArray) = bytes.toByteString().sha256().hex()
    private val spec = AlignModelSpec(
        "m", "v1",
        listOf(
            PackFile("model.int8.onnx", "https://huggingface.co/x/model.int8.onnx", model.size.toLong(), sha(model)),
            PackFile("tokens.txt", "https://huggingface.co/x/tokens.txt", tokens.size.toLong(), sha(tokens)),
        ),
    )
    private val root = Files.createTempDirectory("align-model").toFile().also { it.deleteOnExit() }.toOkioPath()
    private val requests = mutableListOf<String?>()

    private fun client(body: (String) -> ByteArray = { if (it.endsWith("tokens.txt")) tokens else model }) = HttpClient(
        MockEngine { request ->
            val bytes = body(request.url.toString())
            val range = request.headers["Range"]
            requests += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            if (range == null) respond(bytes, HttpStatusCode.OK)
            else respond(
                bytes.copyOfRange(from, bytes.size), HttpStatusCode.PartialContent,
                headersOf(HttpHeaders.ContentRange, "bytes $from-${bytes.size - 1}/${bytes.size}"),
            )
        },
    )

    private fun store(client: HttpClient = client()) = AlignModelStore(root, client, { Long.MAX_VALUE }, spec)

    @Test
    fun `downloads both files with progress and finds them afterwards`() = runTest {
        val store = store()
        assertNull(store.filesIfPresent())
        assertEquals(spec.totalBytes, store.downloadBytesNeeded())
        val progress = mutableListOf<Long>()
        val files = store.ensure { done, _ -> progress += done }
        assertTrue(files.model.toFile().readBytes().contentEquals(model))
        assertEquals(spec.totalBytes, progress.last())
        assertNotNull(store.filesIfPresent())
        assertEquals(0L, store.downloadBytesNeeded())
    }

    @Test
    fun `a partial download is resumed with a Range request and counts less`() = runTest {
        val store = store()
        val partial = (root / "m" / "v1").also { it.toFile().mkdirs() } / "model.int8.onnx.part"
        partial.toFile().writeBytes(model.copyOf(100_000))
        assertEquals(spec.totalBytes - 100_000, store.downloadBytesNeeded())
        store.ensure()
        assertTrue(requests.contains("bytes=100000-"), "$requests")
        assertTrue(store.filesIfPresent()!!.model.toFile().readBytes().contentEquals(model))
    }

    @Test
    fun `a file with the wrong hash is refused and nothing is installed`() = runTest {
        val bad = client { if (it.endsWith("tokens.txt")) tokens else ByteArray(model.size) }
        assertFailsWith<IllegalStateException> { store(bad).ensure() }
        assertNull(store(bad).filesIfPresent())
    }

    @Test
    fun `not enough free space stops before downloading`() = runTest {
        val tight = AlignModelStore(root, client(), { 1_000L }, spec)
        assertFailsWith<IllegalStateException> { tight.ensure() }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `delete removes the model and its partial files`() = runTest {
        val store = store()
        store.ensure()
        store.delete()
        assertNull(store.filesIfPresent())
        assertTrue(!(root / "m").toFile().exists())
    }

    @Test
    fun `only Hugging Face hosts are trusted`() {
        assertTrue(isHuggingFaceHost("cdn-lfs.huggingface.co"))
        assertTrue(isHuggingFaceHost("cas-bridge.xet.hf.co"))
        assertTrue(!isHuggingFaceHost("evilhuggingface.co"))
        assertTrue(!isHuggingFaceHost("huggingface.co.evil.com"))
    }
}
