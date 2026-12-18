package com.retro99.reader.ui.tts

import java.io.File
import java.io.IOException
import java.nio.file.Files
import okio.Path.Companion.toOkioPath
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TtsModelPathsTest {

    private val root: File = Files.createTempDirectory("tts-paths").toFile()

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `resolves plain and nested relative paths inside the directory`() {
        // When
        val plain = root.toOkioPath().resolveInside("model.int8.onnx")
        val nested = root.toOkioPath().resolveInside("data/voices.bin")

        // Then
        assertEquals(File(root.canonicalFile, "model.int8.onnx").toOkioPath(), plain)
        assertEquals(File(root.canonicalFile, "data/voices.bin").toOkioPath(), nested)
    }

    @Test
    fun `rejects paths escaping the directory`() {
        // Given
        val escapes = listOf("..", "../x", "a/../../x", ".", "a/..", "../${root.name}x/f")

        // Then
        escapes.forEach { path ->
            assertFailsWith<IOException>(path) { root.toOkioPath().resolveInside(path) }
        }
    }

    @Test
    fun `keeps absolute child paths under the directory`() {
        // When
        val resolved = root.toOkioPath().resolveInside("/etc/passwd")

        // Then
        assertEquals(File(root.canonicalFile, "etc/passwd").toOkioPath(), resolved)
    }

    @Test
    fun `rejects symlinks pointing outside the directory`() {
        // Given
        val outside = Files.createTempDirectory("tts-outside").toFile()
        try {
            Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())

            // Then
            assertFailsWith<IOException> { root.toOkioPath().resolveInside("link/file") }
        } finally {
            outside.deleteRecursively()
        }
    }

    @Test
    fun `trusted directory rejects a symlinked model root`() {
        // Given
        val outside = Files.createTempDirectory("tts-outside").toFile()
        try {
            File(root, "tts-models").mkdirs()
            Files.createSymbolicLink(File(root, "tts-models/kokoro").toPath(), outside.toPath())

            // Then
            assertNull(trustedDirectory(root.toOkioPath(), "tts-models", "kokoro"))
            assertEquals(
                File(root.canonicalFile, "tts-models/supertonic").toOkioPath(),
                trustedDirectory(root.toOkioPath(), "tts-models", "supertonic"),
            )
        } finally {
            outside.deleteRecursively()
        }
    }

    @Test
    fun `no-follow delete removes links without touching their targets`() {
        // Given
        val outside = Files.createTempDirectory("tts-outside").toFile()
        val victim = File(outside, "keep.txt").apply { writeText("keep") }
        try {
            val dir = File(root, "v1").apply { mkdirs() }
            File(dir, "model.bin").writeText("x")
            Files.createSymbolicLink(File(dir, "link").toPath(), outside.toPath())

            // When
            val deleted = dir.toOkioPath().deleteRecursivelyNoFollow()

            // Then
            assertTrue(deleted)
            assertFalse(dir.exists())
            assertTrue(victim.isFile)
        } finally {
            outside.deleteRecursively()
        }
    }
}
