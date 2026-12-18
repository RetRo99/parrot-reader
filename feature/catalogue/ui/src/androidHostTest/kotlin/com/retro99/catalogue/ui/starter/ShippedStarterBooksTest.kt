package com.retro99.catalogue.ui.starter

import com.github.michaelbull.result.get
import com.retro99.catalogue.domain.bundledEditionHashes
import com.retro99.server.api.CatalogueDownloadOutcome
import com.retro99.server.api.CatalogueFileSink
import com.retro99.server.api.CataloguePublicationDocument
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ShippedStarterBooksTest {
    @Test fun every_featured_classic_has_its_exact_standard_ebooks_file_on_device() {
        val starter = parseStarterBooks(File("src/commonMain/composeResources/files/starter-books.json").readText())
        assertEquals("bundled-standard-ebooks", starter.catalogueId)
        assertEquals("Pride and Prejudice", starter.books.first().title)
        assertEquals(STARTER_LIBRARY_FILES.toSet(), starter.books.map { it.address.substringAfterLast('/') + ".epub" }.toSet())
        starter.books.forEach { book ->
            val file = File("src/commonMain/composeResources/files/starter-library", book.address.substringAfterLast('/') + ".epub")
            val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            assertEquals(digest, bundledEditionHashes[book.address])
        }
    }

    @Test fun publication_download_uses_the_selected_edition_bytes_and_rejects_another_locator() = runTest {
        val root = File("src/commonMain/composeResources")
        val catalogue = BundledClassicCatalogue { path -> File(root, path).readBytes() }
        val book = catalogue.books().first()
        assertNull(catalogue.pageAt("https://standardebooks.org/ebooks/another-author/pride-and-prejudice"))
        val document = assertIs<CataloguePublicationDocument>(
            catalogue.getDocument(assertNotNull(catalogue.pageAt(book.address))).get(),
        )
        val publication = document.publication
        val locator = assertNotNull(catalogue.locate(document, publication, publication.acquisitionChoices.single()))
        val received = ByteArrayOutputStream()
        val sink = object : CatalogueFileSink {
            override suspend fun write(buffer: ByteArray, length: Int) = received.write(buffer, 0, length)
        }
        assertIs<CatalogueDownloadOutcome.Complete>(catalogue.download(locator, sink))
        assertContentEquals(File(root, "files/starter-library/pride-and-prejudice.epub").readBytes(), received.toByteArray())
        assertIs<CatalogueDownloadOutcome.Failed>(
            catalogue.download(locator.copy(publicationKey = catalogue.books().last().address), sink),
        )
    }

    // The bundled books are whole EPUBs (stored "mimetype" entry first, as the format asks), small
    // enough to ship in every app and the web bundle, and each one is listed for import.
    @Test fun bundledStarterLibraryIsListedEpubs() {
        val folder = File("src/commonMain/composeResources/files/starter-library")
        assertEquals(STARTER_LIBRARY_FILES.sorted(), folder.list().orEmpty().sorted())
        val files = STARTER_LIBRARY_FILES.map { File(folder, it) }
        files.forEach { file ->
            ZipFile(file).use { zip ->
                assertEquals("mimetype", zip.entries().nextElement().name, file.name)
                assertEquals("application/epub+zip", zip.getInputStream(zip.getEntry("mimetype")).readBytes().decodeToString(), file.name)
                assertTrue(zip.getEntry("META-INF/container.xml") != null, file.name)
            }
        }
        assertTrue(files.sumOf { it.length() } < 3_000_000, "starter library is ${files.sumOf { it.length() }} bytes")
    }
}
