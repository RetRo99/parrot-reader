package com.retro99.epub.implementation.check

import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileLimits
import com.retro99.epub.api.EpubFileProblem
import com.retro99.epub.implementation.zip.ZipArchive
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EpubFileCheckTest {

    private suspend fun check(bytes: ByteArray): EpubFileCheck = checkEpub(ByteArraySource(bytes))

    private suspend fun problem(bytes: ByteArray): EpubFileProblem? = (check(bytes) as? EpubFileCheck.NotAnEpub)?.problem

    private fun withEntries(vararg extra: TestEntry): ByteArray = TestZip.build(TestEpub.entries() + extra)

    @Test
    fun `a minimal epub is valid whether its entries are stored or deflated`() = runTest {
        assertEquals(EpubFileCheck.Valid, check(TestEpub.valid(deflated = false)))
        assertEquals(EpubFileCheck.Valid, check(TestEpub.valid(deflated = true)))
    }

    @Test
    fun `the file is closed after a check whatever the answer`() = runTest {
        listOf(TestEpub.valid(), ByteArray(0), "<html></html>".encodeToByteArray(), TestEpub.valid().copyOf(40)).forEach { bytes ->
            val source = ByteArraySource(bytes)
            checkEpub(source)
            assertTrue(source.closed)
        }
    }

    @Test
    fun `an empty file is not a book`() = runTest {
        assertEquals(EpubFileProblem.Empty, problem(ByteArray(0)))
    }

    @Test
    fun `a web page is not a book`() = runTest {
        val page = "<!DOCTYPE html><html><body>Please sign in to download.</body></html>".encodeToByteArray()
        assertEquals(EpubFileProblem.NotAZip, problem(page))
        assertEquals(EpubFileProblem.NotAZip, problem("PK".encodeToByteArray()))
    }

    @Test
    fun `a truncated download is not a book`() = runTest {
        val whole = TestEpub.valid()
        listOf(whole.size - 1, whole.size / 2, 64).forEach { length ->
            assertEquals(EpubFileProblem.NotAZip, problem(whole.copyOf(length)), "cut at $length")
        }
    }

    @Test
    fun `a zip that is not an epub is not a book`() = runTest {
        val plainZip = TestZip.build(listOf(TestEntry("readme.txt", "hello")))
        assertEquals(EpubFileProblem.MimetypeNotFirst, problem(plainZip))
    }

    @Test
    fun `mimetype must be the first entry`() = runTest {
        val entries = TestEpub.entries()
        val reordered = listOf(entries[1], entries[0], entries[2], entries[3])
        assertEquals(EpubFileProblem.MimetypeNotFirst, problem(TestZip.build(reordered)))
    }

    @Test
    fun `mimetype must say epub`() = runTest {
        val entries = listOf(TestEntry("mimetype", "application/zip")) + TestEpub.entries().drop(1)
        assertEquals(EpubFileProblem.WrongMimetype, problem(TestZip.build(entries)))
        val padded = listOf(TestEntry("mimetype", "application/epub+zip\n")) + TestEpub.entries().drop(1)
        assertEquals(EpubFileCheck.Valid, check(TestZip.build(padded)))
    }

    @Test
    fun `container xml must exist`() = runTest {
        val entries = TestEpub.entries().filterNot { entry -> entry.name == "META-INF/container.xml" }
        assertEquals(EpubFileProblem.NoContainer, problem(TestZip.build(entries)))
    }

    @Test
    fun `the container must point at a package document that exists`() = runTest {
        val missing = TestEpub.entries().filterNot { entry -> entry.name == "OEBPS/content.opf" }
        assertEquals(EpubFileProblem.NoPackageDocument, problem(TestZip.build(missing)))

        val noRootfile = TestEpub.entries().map { entry ->
            if (entry.name == "META-INF/container.xml") TestEntry(entry.name, "<container><rootfiles/></container>") else entry
        }
        assertEquals(EpubFileProblem.NoPackageDocument, problem(TestZip.build(noRootfile)))
    }

    private fun withContainer(fullPath: String, tag: String = "rootfile", packageName: String = "OEBPS/content.opf"): ByteArray {
        val container = """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:ocf="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><$tag full-path="$fullPath" media-type="application/oebps-package+xml"/></rootfiles></container>"""
        return TestZip.build(
            TestEpub.entries().map { entry ->
                when (entry.name) {
                    "META-INF/container.xml" -> TestEntry(entry.name, container)
                    "OEBPS/content.opf" -> TestEntry(packageName, TestEpub.PACKAGE)
                    else -> entry
                }
            },
        )
    }

    private suspend fun containerProblem(bytes: ByteArray): EpubFileProblem? = certainNonEpubProblem(ZipArchive.open(ByteArraySource(bytes)))

    @Test
    fun `a package path written with encoding a leading slash or dot another case or a prefixed tag still resolves`() = runTest {
        val books = listOf(
            withContainer("OEBPS/con%74ent.opf"),
            withContainer("./OEBPS/content.opf"),
            withContainer("/OEBPS/content.opf"),
            withContainer("OEBPS/CONTENT.OPF"),
            withContainer("OEBPS/content.opf", tag = "ocf:rootfile"),
            withContainer("OEBPS/Caf%C3%A9.opf", packageName = "OEBPS/Café.opf"),
        )
        books.forEachIndexed { index, bytes ->
            assertEquals(null, containerProblem(bytes), "book $index")
            assertEquals(EpubFileCheck.Valid, check(bytes), "book $index")
        }
    }

    @Test
    fun `accented folders in another Unicode form backslashes and dot dot paths still resolve`() = runTest {
        val books = listOf(
            // NFD in the container, NFC in the zip, and the other way round.
            withContainer("OEBPS/Cafe\u0301/content.opf", packageName = "OEBPS/Caf\u00e9/content.opf"),
            withContainer("OEBPS/Caf\u00e9/content.opf", packageName = "OEBPS/Cafe\u0301/content.opf"),
            withContainer("OEBPS\\content.opf"),
            // Relative to the container's own folder, META-INF.
            withContainer("../OEBPS/content.opf"),
        )
        books.forEachIndexed { index, bytes ->
            assertEquals(null, containerProblem(bytes), "book $index")
            assertEquals(EpubFileCheck.Valid, check(bytes), "book $index")
        }
    }

    @Test
    fun `only a zip with no container and no opf anywhere is certainly no epub`() = runTest {
        val neither = TestZip.build(TestEpub.entries().filterNot { it.name == "META-INF/container.xml" || it.name.endsWith(".opf") })
        assertEquals(EpubFileProblem.NoContainer, containerProblem(neither))
        // No container but a package document: the reader can find it, so it is not refused.
        val noContainer = TestZip.build(TestEpub.entries().filterNot { entry -> entry.name == "META-INF/container.xml" })
        assertEquals(null, containerProblem(noContainer), "no container, opf present")
        // A container whose rootfile resolves by no reading, while an .opf exists: accepted by the import check, still not Valid for the strict one.
        assertEquals(null, containerProblem(withContainer("OEBPS/missing.opf")), "container names a missing opf")
        assertEquals(EpubFileProblem.NoPackageDocument, (check(withContainer("OEBPS/missing.opf")) as EpubFileCheck.NotAnEpub).problem)
    }

    @Test
    fun `a package document that is another archive is rejected`() = runTest {
        val nested = TestEpub.entries().map { entry ->
            if (entry.name == "OEBPS/content.opf") TestEntry(entry.name, TestEpub.valid()) else entry
        }
        assertEquals(EpubFileProblem.NoPackageDocument, problem(TestZip.build(nested)))

        val notPackage = TestEpub.entries().map { entry ->
            if (entry.name == "OEBPS/content.opf") TestEntry(entry.name, "<html><body>hi</body></html>") else entry
        }
        assertEquals(EpubFileProblem.NoPackageDocument, problem(TestZip.build(notPackage)))
    }

    @Test
    fun `entries that would escape the book folder are rejected`() = runTest {
        listOf(
            "../outside.xhtml",
            "OEBPS/../../outside.xhtml",
            "/etc/passwd",
            "C:/Windows/system.ini",
            "OEBPS\\..\\outside.xhtml",
            "OEBPS/bad\u0000name.xhtml",
        ).forEach { name ->
            assertEquals(EpubFileProblem.UnsafeEntryPath, problem(withEntries(TestEntry(name, "x"))), name)
        }
    }

    @Test
    fun `ordinary entry names are allowed`() = runTest {
        listOf("OEBPS/chapter 1.xhtml", "OEBPS/images/cover..jpg", "OEBPS/..hidden", "OEBPS/Größe/ü.xhtml", "OEBPS/a:b.txt")
            .forEach { name -> assertTrue(isSafeEntryPath(name), name) }
        assertFalse(isSafeEntryPath(""))
        assertFalse(isSafeEntryPath(".."))
    }

    @Test
    fun `more entries than the limit is rejected`() = runTest {
        val many = TestEpub.entries() + List(EpubFileLimits.MAX_ENTRIES) { index -> TestEntry("OEBPS/f$index", "") }
        assertEquals(EpubFileProblem.TooManyEntries, problem(TestZip.build(many)))
    }

    @Test
    fun `an archive that claims to unpack past the size limit is rejected`() = runTest {
        val bomb = withEntries(
            TestEntry("OEBPS/a.bin", ByteArray(8), claimedUncompressedSize = 0xFFFF_FFF0L),
        )
        assertEquals(EpubFileProblem.TooLargeUncompressed, problem(bomb))
    }

    @Test
    fun `a tiny archive that claims a huge expansion is rejected`() = runTest {
        val claimed = EpubFileLimits.RATIO_CHECK_FLOOR_BYTES + 1
        val bomb = withEntries(TestEntry("OEBPS/a.bin", ByteArray(8), deflated = true, claimedUncompressedSize = claimed))
        assertEquals(EpubFileProblem.TooLargeUncompressed, problem(bomb))
    }

    @Test
    fun `entries that share the same data are rejected`() = runTest {
        val overlapping = withEntries(
            TestEntry("OEBPS/copy1.xhtml", ByteArray(0), sharesDataWith = "OEBPS/chapter1.xhtml"),
            TestEntry("OEBPS/copy2.xhtml", ByteArray(0), sharesDataWith = "OEBPS/chapter1.xhtml"),
        )
        assertEquals(EpubFileProblem.MalformedArchive, problem(overlapping))
    }

    @Test
    fun `a name used twice is rejected`() = runTest {
        val twice = withEntries(TestEntry("OEBPS/chapter1.xhtml", "other"))
        assertEquals(EpubFileProblem.MalformedArchive, problem(twice))
    }

    @Test
    fun `an archive glued to other data is rejected`() = runTest {
        val epub = TestEpub.valid()
        val page = "<html><body>".encodeToByteArray()
        assertEquals(EpubFileProblem.NotAZip, problem(TestZip.build(TestEpub.entries(), prefix = page)))
        assertEquals(EpubFileProblem.MalformedArchive, problem(TestZip.build(TestEpub.entries(), suffix = ByteArray(16))))
        assertEquals(EpubFileProblem.MalformedArchive, problem(TestZip.build(TestEpub.entries(), prefix = epub)))
        assertEquals(EpubFileProblem.MalformedArchive, problem(epub + epub))
    }

    @Test
    fun `a directory that lists fewer entries than it declares is rejected`() = runTest {
        val lying = TestZip.build(TestEpub.entries(), claimedEntryCount = 9)
        assertEquals(EpubFileProblem.MalformedArchive, problem(lying))
    }

    @Test
    fun `encrypted content documents mean the book is protected`() = runTest {
        val aes = TestEpub.encryption("http://www.w3.org/2001/04/xmlenc#aes256-cbc", "OEBPS/chapter1.xhtml")
        assertEquals(EpubFileCheck.Protected, check(withEntries(TestEntry("META-INF/encryption.xml", aes))))
        assertEquals(EpubFileCheck.Protected, check(withEntries(TestEntry("META-INF/encryption.xml", aes, deflated = true))))
    }

    @Test
    fun `font obfuscation alone is not protection`() = runTest {
        listOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC").forEach { algorithm ->
            val fonts = TestEpub.encryption(algorithm, "OEBPS/fonts/serif.otf")
            assertEquals(EpubFileCheck.Valid, check(withEntries(TestEntry("META-INF/encryption.xml", fonts))), algorithm)
        }
    }

    @Test
    fun `obfuscated fonts next to encrypted content is still protected`() = runTest {
        val mixed = """<encryption xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
            <enc:EncryptedData><enc:EncryptionMethod Algorithm="http://www.idpf.org/2008/embedding"/>
              <enc:CipherData><enc:CipherReference URI="OEBPS/fonts/serif.otf"/></enc:CipherData></enc:EncryptedData>
            <enc:EncryptedData><enc:EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes256-cbc"/>
              <KeyInfo><EncryptedKey><EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#rsa-1_5"/></EncryptedKey></KeyInfo>
              <enc:CipherData><enc:CipherReference URI="OEBPS/chapter1.xhtml"/></enc:CipherData></enc:EncryptedData>
            </encryption>"""
        assertEquals(EpubFileCheck.Protected, check(withEntries(TestEntry("META-INF/encryption.xml", mixed))))
    }

    @Test
    fun `encrypted data with no stated method is protected`() = runTest {
        val unknown = "<encryption><EncryptedData><CipherData><CipherReference URI=\"OEBPS/chapter1.xhtml\"/></CipherData></EncryptedData></encryption>"
        assertEquals(EpubFileCheck.Protected, check(withEntries(TestEntry("META-INF/encryption.xml", unknown))))
    }

    @Test
    fun `an empty encryption file protects nothing`() = runTest {
        assertEquals(EpubFileCheck.Valid, check(withEntries(TestEntry("META-INF/encryption.xml", "<encryption/>"))))
    }

    @Test
    fun `zip level encryption of an entry is protected`() = runTest {
        val encrypted = withEntries(TestEntry("OEBPS/chapter2.xhtml", ByteArray(12), flags = 0x1))
        assertEquals(EpubFileCheck.Protected, check(encrypted))
    }

    @Test
    fun `protected content is found even when the archive is structurally not an epub`() = runTest {
        val encryption = TestEpub.encryption("http://www.w3.org/2001/04/xmlenc#aes256-cbc", "OEBPS/chapter1.xhtml")
        val malformed = TestZip.build(TestEpub.entries().filterNot { it.name == "META-INF/container.xml" } +
            TestEntry("META-INF/encryption.xml", encryption))

        assertEquals(EpubFileCheck.Protected, check(malformed))
    }

    @Test
    fun `zip encrypted entries are found before epub structure is validated`() = runTest {
        val malformed = TestZip.build(listOf(TestEntry("OEBPS/chapter.xhtml", "ciphertext".encodeToByteArray(), flags = 0x1)))

        assertEquals(EpubFileCheck.Protected, check(malformed))
    }

    @Test
    fun `font obfuscation in a structurally invalid archive is not DRM`() = runTest {
        val encryption = TestEpub.encryption("http://www.idpf.org/2008/embedding", "OEBPS/fonts/serif.otf")
        val malformed = TestZip.build(TestEpub.entries().filterNot { it.name == "META-INF/container.xml" } +
            TestEntry("META-INF/encryption.xml", encryption))

        assertEquals(EpubFileCheck.NotAnEpub(EpubFileProblem.NoContainer), check(malformed))
    }

    @Test
    fun `a missing file is unreadable`() = runTest {
        val checker = EpubFileCheckerImpl().apply { openSource = { null } }
        assertEquals(EpubFileCheck.NotAnEpub(EpubFileProblem.Unreadable), checker.check("/nowhere/book.epub"))
        val throwing = EpubFileCheckerImpl().apply { openSource = { error("denied") } }
        assertEquals(EpubFileCheck.NotAnEpub(EpubFileProblem.Unreadable), throwing.check("/nowhere/book.epub"))
    }

    @Test
    fun `the checker reads the file it is given`() = runTest {
        val checker = EpubFileCheckerImpl().apply { openSource = { ByteArraySource(TestEpub.valid()) } }
        assertEquals(EpubFileCheck.Valid, checker.check("/staging/a.epub.part"))
    }

    @Test
    fun `the head is the first bytes and the entry names or null names for a non ZIP`() = runTest {
        val epub = TestEpub.valid()
        val zipHead = EpubFileCheckerImpl().apply { openSource = { ByteArraySource(epub) } }.readHead("a.epub", 64)
        assertEquals(epub.copyOf(64).toList(), zipHead?.header?.toList())
        assertEquals(TestEpub.entries().map { it.name }, zipHead?.zipEntryNames)

        val pdf = "%PDF-1.7 not a zip at all, long enough for an end record search".encodeToByteArray()
        val pdfHead = EpubFileCheckerImpl().apply { openSource = { ByteArraySource(pdf) } }.readHead("a.pdf", 64)
        assertEquals(pdf.toList(), pdfHead?.header?.toList()) // shorter than 64: the whole file
        assertEquals(null, pdfHead?.zipEntryNames)

        assertEquals(null, EpubFileCheckerImpl().apply { openSource = { null } }.readHead("gone", 64))
    }

    // ---- a MOBI or AZW3 turned into an EPUB on import (KOReader sync has the original, so the ids never match) ----

    /** A package document as the converter writes it (lib/mobi Epub.kt): its identifier id, and the fixed modified date. */
    private fun converterPackage(modified: String = "2000-01-01T00:00:00Z", dcDate: String? = null, identifierId: String = "bookid") = """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="$identifierId">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="$identifierId">urn:uuid:1</dc:identifier>
<dc:title>The Lantern Ferry</dc:title>
<dc:language>en</dc:language>
${dcDate?.let { "<dc:date>$it</dc:date>" }.orEmpty()}
<meta property="dcterms:modified">$modified</meta>
</metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml"/></manifest>
<spine><itemref idref="c1"/></spine>
</package>"""

    private fun epubWith(opf: String): ByteArray =
        TestZip.build(TestEpub.entries().map { entry -> if (entry.name == "OEBPS/content.opf") TestEntry(entry.name, opf) else entry })

    @Test
    fun `an epub the converter wrote is a Kindle conversion`() = runTest {
        assertTrue(isKindleConversion(ByteArraySource(epubWith(converterPackage()))))
    }

    @Test
    fun `an epub with that date in dc date and another modified date is not a Kindle conversion`() = runTest {
        val real = epubWith(converterPackage(modified = "2024-05-01T10:00:00Z", dcDate = "2000-01-01T00:00:00Z"))

        assertFalse(isKindleConversion(ByteArraySource(real)))
    }

    @Test
    fun `the date elsewhere in the package or in a comment is not the stamp`() = runTest {
        val opf = converterPackage(modified = "2024-05-01T10:00:00Z").replace("</metadata>", "<meta name=\"note\" content=\"2000-01-01T00:00:00Z\"/><!-- 2000-01-01T00:00:00Z --></metadata>")

        assertFalse(isKindleConversion(ByteArraySource(epubWith(opf))))
    }

    @Test
    fun `an epub stamped with that date by another tool is not a Kindle conversion`() = runTest {
        assertFalse(isKindleConversion(ByteArraySource(epubWith(converterPackage(identifierId = "uid")))))
    }

    @Test
    fun `an ordinary epub and something that is no epub are not a Kindle conversion`() = runTest {
        assertFalse(isKindleConversion(ByteArraySource(TestEpub.valid())))
        assertFalse(isKindleConversion(ByteArraySource("<html></html>".encodeToByteArray())))
        assertFalse(isKindleConversion(ByteArraySource(ByteArray(0))))
    }

    @Test
    fun `the source is closed after asking`() = runTest {
        val source = ByteArraySource(TestEpub.valid())
        isKindleConversion(source)
        assertTrue(source.closed)
    }
}
