package com.retro99.reader.ui.tts

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnVoicePackTest {
    private val root = Files.createTempDirectory("ownvoice-pack").toFile()
    private val fs = FileSystem.SYSTEM
    private val target: Path = File(root, "pocket").toOkioPath()
    private val archive: Path = File(root, "model.tar.bz2").toOkioPath()

    @AfterTest fun cleanup() { root.deleteRecursively() }

    private fun content(name: String) = name.encodeToByteArray() + ByteArray(50) { 7 }

    private fun makeArchive(entries: List<Pair<String, ByteArray>>) {
        TarArchiveOutputStream(BZip2CompressorOutputStream(File(archive.toString()).outputStream())).use { tar ->
            entries.forEach { (name, bytes) ->
                tar.putArchiveEntry(TarArchiveEntry(name).also { it.size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
    }

    private fun fullBundle(prefix: String = "sherpa-onnx-pocket-tts-int8-2026-01-26/") =
        OWN_VOICE_MODEL_FILES.map { "$prefix$it" to content(it) } + listOf("${prefix}test_wavs/person.wav" to ByteArray(30), "${prefix}LICENSE" to ByteArray(5))

    @Test
    fun `the wanted files are unpacked flat into the target`() {
        makeArchive(fullBundle())
        installOwnVoiceArchive(fs, archive, target)
        OWN_VOICE_MODEL_FILES.forEach { name -> assertContentEquals(content(name), fs.read(target / name) { readByteArray() }, name) }
    }

    @Test
    fun `other people's test clips and the rest of the bundle are never unpacked`() {
        makeArchive(fullBundle())
        installOwnVoiceArchive(fs, archive, target)
        assertEquals((OWN_VOICE_MODEL_FILES + "installed.txt").sorted(), fs.list(target).map { it.name }.sorted(), "the model files and the completion marker, nothing else")
    }

    @Test
    fun `a bundle missing one file installs nothing`() {
        makeArchive(fullBundle().filterNot { it.first.endsWith("encoder.onnx") })
        assertFailsWith<java.io.IOException> { installOwnVoiceArchive(fs, archive, target) }
        assertFalse(fs.exists(target))
        assertTrue(root.listFiles()!!.none { it.name.endsWith(".staging") })
    }

    @Test
    fun `an entry that climbs out of the folder is not taken`() {
        makeArchive(fullBundle().map { (name, bytes) -> if (name.endsWith("vocab.json")) "../vocab.json" to bytes else name to bytes })
        assertFailsWith<java.io.IOException> { installOwnVoiceArchive(fs, archive, target) }
        assertFalse(File(root, "vocab.json").exists())
        assertFalse(fs.exists(target))
    }

    @Test
    fun `a file that is not an archive installs nothing`() {
        fs.write(archive) { write(ByteArray(1000) { 3 }) }
        assertFailsWith<java.io.IOException> { installOwnVoiceArchive(fs, archive, target) }
        assertFalse(fs.exists(target))
    }

    @Test
    fun `installing again replaces the earlier files`() {
        makeArchive(fullBundle())
        installOwnVoiceArchive(fs, archive, target)
        makeArchive(OWN_VOICE_MODEL_FILES.map { "x/$it" to ByteArray(9) { 1 } })
        installOwnVoiceArchive(fs, archive, target)
        assertContentEquals(ByteArray(9) { 1 }, fs.read(target / "vocab.json") { readByteArray() })
    }

    @Test
    fun `a failed install keeps the earlier working install`() {
        makeArchive(fullBundle())
        installOwnVoiceArchive(fs, archive, target)
        fs.write(archive) { write(ByteArray(100)) }
        assertFailsWith<java.io.IOException> { installOwnVoiceArchive(fs, archive, target) }
        assertTrue(fs.exists(target / "encoder.onnx"))
    }

    @Test
    fun `the download address is the owners tts-models release and the hash is 64 hex digits`() {
        assertTrue(OWN_VOICE_MODEL_URL.startsWith("https://github.com/RetRo99/tts-models/releases/download/"))
        assertTrue(Regex("[0-9a-f]{64}").matches(OWN_VOICE_MODEL_SHA256))
    }

    @Test
    fun `the pinned archive is the copy in the owners tts-models release`() {
        assertEquals("2f3b88823cbbb9bf0b2477ec8ae7b3fec417b3a87b6bb5f256dba66f2ad967cb", OWN_VOICE_MODEL_SHA256)
        assertEquals(98_336_520L, OWN_VOICE_MODEL_ARCHIVE_BYTES)
    }

    // ---- a disk that fills up, and a model that is only half there ----

    /** A file system whose writes fail with "No space left on device" once [limit] bytes went through. */
    private class FullDisk(delegate: FileSystem, private var limit: Long) : okio.ForwardingFileSystem(delegate) {
        override fun sink(file: Path, mustCreate: Boolean): okio.Sink {
            val real = super.sink(file, mustCreate)
            return object : okio.ForwardingSink(real) {
                override fun write(source: okio.Buffer, byteCount: Long) {
                    if (byteCount > limit) throw java.io.IOException("write failed: ENOSPC (No space left on device)")
                    limit -= byteCount
                    super.write(source, byteCount)
                }
            }
        }
    }

    @Test
    fun `a full disk while unpacking is reported as not enough space`() {
        makeArchive(fullBundle().map { (name, bytes) -> name to bytes.copyOf(40_000) })
        val failure = runCatching { installOwnVoiceArchive(FullDisk(fs, limit = 100_000), archive, target) }.exceptionOrNull()
        assertTrue(failure != null, "the install should fail")
        assertEquals(com.retro99.reader.ui.reader.OwnVoiceFailure.NoSpace, classifyOwnVoiceInstallFailure(failure))
    }

    @Test
    fun `the usual full disk messages all mean no space`() {
        listOf("No space left on device", "ENOSPC", "write failed: ENOSPC (No space left on device)", "Disk quota exceeded", "not enough space on the disk")
            .forEach { message ->
                assertEquals(com.retro99.reader.ui.reader.OwnVoiceFailure.NoSpace, classifyOwnVoiceInstallFailure(java.io.IOException(message)), message)
                assertEquals(com.retro99.reader.ui.reader.OwnVoiceFailure.NoSpace, classifyOwnVoiceInstallFailure(okio.IOException(message)), message)
            }
    }

    @Test
    fun `a full disk found as the cause of the error still means no space`() =
        assertEquals(
            com.retro99.reader.ui.reader.OwnVoiceFailure.NoSpace,
            classifyOwnVoiceInstallFailure(java.io.IOException("The model archive could not be read", java.io.IOException("No space left on device"))),
        )

    @Test
    fun `a bad download and a lost connection are still told apart`() {
        assertEquals(com.retro99.reader.ui.reader.OwnVoiceFailure.Corrupt, classifyOwnVoiceInstallFailure(java.io.IOException("Pack verification failed")))
        assertEquals(com.retro99.reader.ui.reader.OwnVoiceFailure.Corrupt, classifyOwnVoiceInstallFailure(java.io.IOException("The model archive lacks vocab.json")))
        assertEquals(com.retro99.reader.ui.reader.OwnVoiceFailure.Network, classifyOwnVoiceInstallFailure(java.io.IOException("Connection reset")))
    }

    @Test
    fun `a failed install leaves no partial files behind`() {
        makeArchive(fullBundle())
        installOwnVoiceArchive(fs, archive, target)
        val before = fs.list(target).map { it.name }.sorted()
        val staging = File(root, "pocket.staging").also { it.mkdirs(); File(it, "lm_main.int8.onnx").writeBytes(ByteArray(10)) }
        val old = File(root, "pocket.old").also { it.mkdirs(); File(it, "x").writeBytes(ByteArray(3)) }
        discardPartialOwnVoiceInstall(fs, archive, target)
        assertFalse(fs.exists(archive), "the download is removed")
        assertFalse(staging.exists(), "the staging folder is removed")
        assertFalse(old.exists(), "the old copy folder is removed")
        assertEquals(before, fs.list(target).map { it.name }.sorted(), "an earlier complete install is not touched")
    }

    @Test
    fun `a model folder is complete only after a finished install`() {
        assertFalse(ownVoiceModelComplete(fs, target))
        makeArchive(fullBundle())
        installOwnVoiceArchive(fs, archive, target)
        assertTrue(ownVoiceModelComplete(fs, target))
    }

    @Test
    fun `all files present but no completion marker is not installed`() {
        fs.createDirectories(target)
        OWN_VOICE_MODEL_FILES.forEach { name -> fs.write(target / name) { write(content(name)) } }
        assertFalse(ownVoiceModelComplete(fs, target), "files copied in by hand, or left by an interrupted unpack")
    }

    @Test
    fun `a file cut short after the install makes the model incomplete`() {
        makeArchive(fullBundle())
        installOwnVoiceArchive(fs, archive, target)
        fs.write(target / "lm_main.int8.onnx") { write(ByteArray(5)) }
        assertFalse(ownVoiceModelComplete(fs, target))
    }

    @Test
    fun `a missing file after the install makes the model incomplete`() {
        makeArchive(fullBundle())
        installOwnVoiceArchive(fs, archive, target)
        fs.delete(target / "decoder.int8.onnx")
        assertFalse(ownVoiceModelComplete(fs, target))
    }

    @Test
    fun `the hash check finds a flipped byte that keeps the size`() {
        makeArchive(fullBundle())
        installOwnVoiceArchive(fs, archive, target)
        assertTrue(verifyOwnVoiceModelHashes(fs, target))
        val file = File(target.toString(), "encoder.onnx")
        file.writeBytes(file.readBytes().also { it[0] = (it[0] + 1).toByte() })
        assertTrue(ownVoiceModelComplete(fs, target), "the cheap check sees only sizes")
        assertFalse(verifyOwnVoiceModelHashes(fs, target))
    }
}

