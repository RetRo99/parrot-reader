package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TtsModelManifestValidatorTest {

    private val validUrl =
        "https://github.com/RetRo99/tts-models/releases/download/models-1/kokoro-voices.bin"

    private val validSha = "ab".repeat(32)

    private fun file(
        path: String = "voices.bin",
        url: String = validUrl,
        size: Long = 1L,
        sha256: String = validSha,
        extractTo: String? = null,
    ) = TtsModelFile(url = url, path = path, size = size, sha256 = sha256, extractTo = extractTo)

    private fun entry(
        version: String = "20260928123911-4",
        path: String = "voices.bin",
        url: String = validUrl,
        extractTo: String? = null,
    ) = TtsModelManifestEntry(
        id = "kokoro",
        version = version,
        files = listOf(
            file(path = path, url = url, extractTo = extractTo),
        ),
    )

    @Test
    fun `the artur pack entry we publish parses and passes the validator`() {
        val manifest = TtsModelManifest.parse("""{"schemaVersion":1,"models":[{"id":"piper-sl-artur","version":"20261114-1","files":[{"url":"https://github.com/RetRo99/tts-models/releases/download/models-piper-sl-artur-20261114-1/piper-sl-artur-sl_SI-artur-medium.onnx","path":"sl_SI-artur-medium.onnx","size":63200492,"sha256":"9222ed93ef425524ad4be0b083369af8ea8db18455576a6016b154192f4ed38c"},{"url":"https://github.com/RetRo99/tts-models/releases/download/models-piper-sl-artur-20261114-1/piper-sl-artur-sl_SI-artur-medium.onnx.json","path":"sl_SI-artur-medium.onnx.json","size":4970,"sha256":"741283430f1fa2be5c61717c6f1fe795a7b9f537491927340dd12f90f3b3cc04"},{"url":"https://github.com/RetRo99/tts-models/releases/download/models-piper-sl-artur-20261114-1/piper-sl-artur-NOTICE.txt","path":"NOTICE.txt","size":1007,"sha256":"c7305a2ff1bd19440cfa38cf70b4d3461ff2336dac8da89267c79de6dbef66ab"}]}]}""")
        val entry = assertNotNull(manifest?.model("piper-sl-artur"))
        assertNull(TtsModelManifestValidator.violation(entry))
        assertEquals(63_206_469L, entry.totalBytes)
        assertEquals(listOf("sl_SI-artur-medium.onnx", "sl_SI-artur-medium.onnx.json", "NOTICE.txt"), entry.files.map { it.path })
    }

    @Test
    fun `a Hugging Face address is not trusted for the artur pack`() {
        val hf = "https://huggingface.co/rhasspy/piper-voices/resolve/main/sl/sl_SI/artur/medium/sl_SI-artur-medium.onnx"
        assertFalse(TtsModelManifestValidator.isTrustedUrl(hf))
        assertFalse(TtsModelManifestValidator.isTrustedRedirectHost("huggingface.co"))
        assertFalse(TtsModelManifestValidator.isTrustedRedirectHost("cdn-lfs.huggingface.co"))
    }

    @Test
    fun `accepts the production manifest shape`() {
        // Given
        val entry = entry(
            path = "espeak-ng-data.zip",
            extractTo = "espeak-ng-data",
        )

        // Then
        assertNull(TtsModelManifestValidator.violation(entry))
    }

    @Test
    fun `rejects traversal in file paths`() {
        val paths = listOf(
            "../evil", "..", ".", "a/../b", "a/./b", "/abs", "a//b", "a/", "",
            "..\\evil", "a b", "%2e%2e/x",
        )
        paths.forEach { path ->
            assertNotNull(TtsModelManifestValidator.violation(entry(path = path)), path)
        }
    }

    @Test
    fun `allows nested relative paths`() {
        assertTrue(TtsModelManifestValidator.isSafeRelativePath("data/voices.bin"))
    }

    @Test
    fun `rejects unsafe extractTo folder names`() {
        listOf("..", ".", "a/b", "../x", "").forEach { extractTo ->
            val entry = entry(path = "x.zip", extractTo = extractTo)
            assertNotNull(TtsModelManifestValidator.violation(entry), extractTo)
        }
    }

    @Test
    fun `rejects unsafe version names`() {
        listOf("..", ".", "a/b", "", "v1/..").forEach { version ->
            assertNotNull(TtsModelManifestValidator.violation(entry(version = version)), version)
        }
    }

    @Test
    fun `rejects urls outside the release download path`() {
        val urls = listOf(
            "http://github.com/RetRo99/tts-models/releases/download/m/f.bin",
            "https://evil.com/RetRo99/tts-models/releases/download/m/f.bin",
            "https://github.com.evil.com/RetRo99/tts-models/releases/download/m/f.bin",
            "https://github.com/Other/tts-models/releases/download/m/f.bin",
            "https://github.com/RetRo99/tts-models/releases/download/../../x/f.bin",
            "https://github.com/RetRo99/tts-models/releases/download/m/f.bin?x=1",
            "https://github.com/RetRo99/tts-models/releases/download/f.bin",
            "file:///etc/passwd",
        )
        urls.forEach { url ->
            assertFalse(TtsModelManifestValidator.isTrustedUrl(url), url)
            assertEquals(
                "untrusted url '$url'",
                TtsModelManifestValidator.violation(entry(url = url)),
            )
        }
    }

    @Test
    fun `rejects entries without files`() {
        val empty = entry().copy(files = emptyList())
        assertEquals("no files", TtsModelManifestValidator.violation(empty))
    }

    @Test
    fun `rejects duplicate file paths`() {
        val duplicated = entry().copy(files = listOf(file(), file()))
        assertNotNull(TtsModelManifestValidator.violation(duplicated))
    }

    @Test
    fun `rejects negative oversized and overflowing sizes`() {
        val max = TtsModelManifestValidator.MAX_FILE_BYTES
        listOf(-1L, max + 1L, Long.MAX_VALUE).forEach { size ->
            val bad = entry().copy(files = listOf(file(size = size)))
            assertNotNull(TtsModelManifestValidator.violation(bad), size.toString())
        }
        // Each file is within the cap, but together they exceed the total.
        val huge = entry().copy(
            files = (0..2).map { index -> file(path = "f$index.bin", size = max) },
        )
        assertEquals("model too large", TtsModelManifestValidator.violation(huge))
    }

    @Test
    fun `rejects malformed sha256`() {
        listOf("", "a", "zz".repeat(32), "ab".repeat(33)).forEach { sha ->
            val bad = entry().copy(files = listOf(file(sha256 = sha)))
            assertNotNull(TtsModelManifestValidator.violation(bad), sha)
        }
    }

    @Test
    fun `allows redirects only to github hosts`() {
        listOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")
            .forEach { host ->
                assertTrue(TtsModelManifestValidator.isTrustedRedirectHost(host), host)
            }
        listOf("evil.com", "githubusercontent.com.evil.com", "evilgithubusercontent.com", "")
            .forEach { host ->
                assertFalse(TtsModelManifestValidator.isTrustedRedirectHost(host), host)
            }
    }
}
