package com.retro99.epub.implementation.check

import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileProblem
import com.retro99.epub.implementation.FixtureEpubs
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The checker against real files, written by the JDK's own ZIP writer and by the test builder. */
class EpubFileCheckDiskTest {

    private val directory: File = Files.createTempDirectory("epub-check").toFile()
    private val checker = EpubFileCheckerImpl()

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `an epub zipped by the jdk with deflated entries is valid`() = runTest {
        assertEquals(EpubFileCheck.Valid, checker.check(FixtureEpubs.plain(directory).path))
        assertEquals(EpubFileCheck.Valid, checker.check(FixtureEpubs.readaloud(directory, audioBytes = 4096).path))
    }

    @Test
    fun `readBytes reads a range clamps at the end and refuses a negative offset`() = runTest {
        val file = File(directory, "range.bin").apply { writeBytes(ByteArray(100) { it.toByte() }) }
        assertEquals((10..14).map { it.toByte() }, checker.readBytes(file.path, 10, 5)!!.toList())
        assertEquals((95..99).map { it.toByte() }, checker.readBytes(file.path, 95, 50)!!.toList(), "length is clamped at the end")
        assertEquals(0, checker.readBytes(file.path, 100, 4)!!.size, "at the end")
        assertEquals(0, checker.readBytes(file.path, 5_000, 4)!!.size, "past the end")
        assertEquals(null, checker.readBytes(file.path, -1, 4))
        assertEquals(null, checker.readBytes(File(directory, "missing").path, 0, 4))
    }

    @Test
    fun `a staged file is checked by its bytes and not by its name`() = runTest {
        val staged = File(directory, "f3a9.epub.part").apply { writeBytes(TestEpub.valid(deflated = true)) }
        assertEquals(EpubFileCheck.Valid, checker.check(staged.path))
    }

    @Test
    fun `invalid files on disk are told apart`() = runTest {
        val page = File(directory, "page.epub.part").apply { writeText("<html><body>Sign in</body></html>") }
        val empty = File(directory, "empty.epub.part").apply { writeBytes(ByteArray(0)) }
        val cut = File(directory, "cut.epub.part").apply {
            writeBytes(FixtureEpubs.plain(directory).readBytes().let { bytes -> bytes.copyOf(bytes.size / 2) })
        }

        assertEquals(EpubFileCheck.NotAnEpub(EpubFileProblem.NotAZip), checker.check(page.path))
        assertEquals(EpubFileCheck.NotAnEpub(EpubFileProblem.Empty), checker.check(empty.path))
        assertEquals(EpubFileCheck.NotAnEpub(EpubFileProblem.NotAZip), checker.check(cut.path))
        assertEquals(
            EpubFileCheck.NotAnEpub(EpubFileProblem.Unreadable),
            checker.check(File(directory, "missing.epub.part").path),
        )
    }
}
