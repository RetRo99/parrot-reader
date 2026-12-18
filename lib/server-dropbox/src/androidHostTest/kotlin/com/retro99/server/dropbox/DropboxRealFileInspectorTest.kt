package com.retro99.server.dropbox

import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.implementation.check.EpubFileCheckerImpl
import kotlinx.coroutines.test.runTest
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** The inspector over the real checker, on files the reader opens although the strict archive check refuses them. */
class DropboxRealFileInspectorTest {
    private val checker = EpubFileCheckerImpl()
    private val inspector = DropboxFileInspector(checker)

    private val container = """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>"""
    private val packageDocument = """<package version="3.0"></package>"""

    private fun zip(vararg parts: Pair<String, String>): String {
        val file = File.createTempFile("book", ".epub").apply { deleteOnExit() }
        ZipOutputStream(file.outputStream()).use { out ->
            parts.forEach { (name, text) ->
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray())
                out.closeEntry()
            }
        }
        return file.path
    }

    @Test
    fun `an EPUB with the mimetype entry last is refused by the strict check and passes the inspector`() = runTest {
        val path = zip(
            "META-INF/container.xml" to container,
            "OEBPS/content.opf" to packageDocument,
            "mimetype" to "application/epub+zip",
        )
        assertIs<EpubFileCheck.NotAnEpub>(checker.check(path))
        assertNull(inspector.problem(path))
    }

    @Test
    fun `an EPUB with encrypted content is still protected`() = runTest {
        val encryption = """<encryption><EncryptedData><EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/></EncryptedData></encryption>"""
        val path = zip(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to container,
            "META-INF/encryption.xml" to encryption,
            "OEBPS/content.opf" to packageDocument,
        )
        assertEquals(DropboxFileProblem.Kind.Protected, inspector.problem(path)!!.kind)
    }

    @Test
    fun `a ZIP that is neither an EPUB nor a comic is broken`() = runTest {
        val path = zip("notes.txt" to "hello")
        assertEquals(DropboxFileProblem.Kind.Broken, inspector.problem(path)!!.kind)
    }

    @Test
    fun `a PDF with junk before the header passes`() = runTest {
        val file = File.createTempFile("book", ".pdf").apply { deleteOnExit() }
        file.writeBytes("\r\n\r\n".encodeToByteArray() + "%PDF-1.4\n".encodeToByteArray())
        assertNull(inspector.problem(file.path))
    }
}
