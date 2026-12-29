package com.retro99.dictionary

import com.retro99.packs.PackFile
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path.Companion.toPath
import java.nio.file.Files
import kotlin.test.*

class BundledDictionaryPackTest {
    private val body = "bundled dictionary"
    private val file = PackFile("english.sqlite", ENGLISH_PACK.files.single().url,
        body.length.toLong(), body.encodeUtf8().sha256().hex())

    @Test fun bundleIsCopiedOnceWithoutADownloadAndSurvivesUpdateRemoval() = runTest {
        val root = Files.createTempDirectory("bundled-dictionary").toString().toPath()
        val fs = FileSystem.SYSTEM
        var reads = 0
        try {
            val pack = BundledDictionaryPack(root, { 100_000_000L }, file, { reads++; body.encodeToByteArray() })
            val previous = root / "bundled-dictionary" / "oewn-2025-1" / file.path
            fs.createDirectories(previous.parent!!)
            fs.write(previous) { writeUtf8("previous bundle") }
            val installed = pack.file()
            assertFalse(fs.exists(previous))
            assertEquals(body, fs.read(installed) { readUtf8() })
            assertEquals(installed, pack.file())
            assertEquals(1, reads)
            // Downloaded updates occupy a different directory.
            fs.createDirectories(root / ENGLISH_PACK.id)
            fs.write(root / ENGLISH_PACK.id / ".active") { writeUtf8("update") }
            fs.deleteRecursively(root / ENGLISH_PACK.id)
            assertEquals(installed, pack.file())
            assertEquals(1, reads)
        } finally { fs.deleteRecursively(root) }
    }

    @Test fun platformInstallAndCachedFileBothReclaimPreviousExtractions() = runTest {
        val root = Files.createTempDirectory("bundled-dictionary").toString().toPath()
        val fs = FileSystem.SYSTEM
        val old = root / "bundled-dictionary" / "oewn-2025-2" / file.path
        val newer = root / "bundled-dictionary" / "oewn-2025-4" / file.path
        val current = root / "bundled-dictionary" / ENGLISH_PACK.version / file.path
        try {
            fs.createDirectories(newer.parent!!)
            fs.write(newer) { writeUtf8("newer") }
            for (alreadyExtracted in listOf(false, true)) {
                if (alreadyExtracted) {
                    fs.createDirectories(current.parent!!)
                    fs.write(current) { writeUtf8(body) }
                }
                fs.createDirectories(old.parent!!)
                fs.write(old) { writeUtf8("old") }
                val pack = BundledDictionaryPack(root, { 100_000_000L }, file, { error("Unexpected resource read") },
                    install = { _, _ -> check(!alreadyExtracted); true })
                assertEquals(current, pack.file())
                assertFalse(fs.exists(old), "Old extraction remains after alreadyExtracted=$alreadyExtracted")
                assertTrue(fs.exists(newer))
            }
        } finally { fs.deleteRecursively(root) }
    }

    @Test fun lowStorageReclaimsOnlyDictionaryFilesBeforeRetryingTheBundledInstall() = runTest {
        val root = Files.createTempDirectory("bundled-dictionary").toString().toPath()
        val fs = FileSystem.SYSTEM
        val directory = root / "bundled-dictionary" / "oewn-2025-2"
        val old = directory / file.path
        val other = directory / "other-file"
        try {
            fs.createDirectories(directory)
            fs.write(old) { writeUtf8("previous bundle") }
            fs.write(other) { writeUtf8("keep") }
            val pack = BundledDictionaryPack(root, { if (fs.exists(old)) 0 else 100_000_000L }, file,
                { body.encodeToByteArray() })
            assertEquals(body, fs.read(pack.file()) { readUtf8() })
            assertEquals("keep", fs.read(other) { readUtf8() })
        } finally { fs.deleteRecursively(root) }
    }

    @Test fun corruptResourceNeverBecomesAnInstalledFile() = runTest {
        val root = Files.createTempDirectory("bundled-dictionary").toString().toPath()
        try {
            val old = root / "bundled-dictionary" / "oewn-2025-2" / file.path
            FileSystem.SYSTEM.createDirectories(old.parent!!)
            FileSystem.SYSTEM.write(old) { writeUtf8("previous bundle") }
            val pack = BundledDictionaryPack(root, { 100_000_000L }, file, { body.reversed().encodeToByteArray() })
            assertFails { pack.file() }
            assertTrue(FileSystem.SYSTEM.exists(old))
            assertFalse(FileSystem.SYSTEM.exists(root / "bundled-dictionary" / ENGLISH_PACK.version / file.path))
        } finally { FileSystem.SYSTEM.deleteRecursively(root) }
    }

    @Test fun insufficientSpaceDoesNotReadTheResource() = runTest {
        val root = Files.createTempDirectory("bundled-dictionary").toString().toPath()
        try {
            val pack = BundledDictionaryPack(root, { 0L }, file, { error("Resource must not be read") })
            assertContains(assertFails { pack.file() }.message.orEmpty(), "Not enough storage")
        } finally { FileSystem.SYSTEM.deleteRecursively(root) }
    }

    @Test fun platformInstallSkipsTheResourceReadAndAFalseOneCopiesAsBefore() = runTest {
        val root = Files.createTempDirectory("bundled-dictionary").toString().toPath()
        val destination = root / "bundled-dictionary" / ENGLISH_PACK.version / file.path
        try {
            val installed = mutableListOf<Pair<okio.Path, PackFile>>()
            val byPlatform = BundledDictionaryPack(root, { 100_000_000L }, file, { error("Resource must not be read") },
                install = { path, packFile -> installed += path to packFile; true })
            assertEquals(destination, byPlatform.file())
            assertEquals(listOf(destination to file), installed)
            assertFalse(FileSystem.SYSTEM.exists(destination))

            val copied = BundledDictionaryPack(root, { 100_000_000L }, file, { body.encodeToByteArray() }, install = { _, _ -> false })
            assertEquals(body, FileSystem.SYSTEM.read(copied.file()) { readUtf8() })
        } finally { FileSystem.SYSTEM.deleteRecursively(root) }
    }

    @Test fun streamingAssetInstallVerifiesAndInstallsWithoutReadingWholeBundle() = runTest {
        val root = Files.createTempDirectory("bundled-dictionary").toString().toPath()
        val fs = FileSystem.SYSTEM
        val destination = root / "bundled-dictionary" / ENGLISH_PACK.version / file.path
        val uri = "file:///android_asset/composeResources/com.retro99.dictionary.resources/files/english.sqlite"
        val opened = mutableListOf<String>()
        try {
            val pack = BundledDictionaryPack(
                root,
                { 100_000_000L },
                file,
                readBytes = { error("Must not read whole bundle into memory") },
                install = { path, packFile ->
                    installBundledFromAsset(
                        uri = uri,
                        destination = path.toString(),
                        size = packFile.size,
                        sha256 = packFile.sha256,
                        openAsset = { asset -> opened += asset; body.byteInputStream() },
                        fs = fs,
                    )
                },
            )
            assertEquals(destination, pack.file())
            assertEquals(listOf("composeResources/com.retro99.dictionary.resources/files/english.sqlite"), opened)
            assertEquals(body, fs.read(destination) { readUtf8() })
            assertFalse(fs.exists(destination.parent!! / "${destination.name}.tmp"))
        } finally { fs.deleteRecursively(root) }
    }

    @Test fun streamingAssetInstallRejectsCorruptOrWrongSizedStreamAndKeepsOldBundle() = runTest {
        val root = Files.createTempDirectory("bundled-dictionary").toString().toPath()
        val fs = FileSystem.SYSTEM
        val old = root / "bundled-dictionary" / "oewn-2025-2" / file.path
        val destination = root / "bundled-dictionary" / ENGLISH_PACK.version / file.path
        val uri = "file:///android_asset/files/english.sqlite"
        try {
            fs.createDirectories(old.parent!!)
            fs.write(old) { writeUtf8("previous bundle") }
            for (bad in listOf(body.reversed(), "$body!")) {
                val error = assertFails {
                    installBundledFromAsset(uri, destination.toString(), file.size, file.sha256, { bad.byteInputStream() }, fs)
                }
                assertContains(error.message.orEmpty(), "invalid")
                assertFalse(fs.exists(destination))
                assertFalse(fs.exists(destination.parent!! / "${destination.name}.tmp"))
                assertTrue(fs.exists(old))
            }
            assertFalse(
                installBundledFromAsset("https://example.invalid/english.sqlite", destination.toString(), file.size, file.sha256, { error("Must not open") }, fs),
            )
        } finally { fs.deleteRecursively(root) }
    }
}
