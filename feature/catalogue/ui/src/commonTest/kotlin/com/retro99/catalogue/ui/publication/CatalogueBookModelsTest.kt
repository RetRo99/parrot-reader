package com.retro99.catalogue.ui.publication

import com.retro99.catalogue.ui.browse.book
import com.retro99.catalogue.ui.browse.text
import com.retro99.server.api.*
import com.retro99.translations.StringRes
import resources.translations.books_media_comic
import resources.translations.books_media_epub
import resources.translations.books_media_pdf
import resources.translations.catalogue_format_audiobook
import kotlin.test.*

class CatalogueBookModelsTest {
    @Test fun default_is_first_openable_across_editions_and_missing_labels_follow_catalogue_order() {
        val first = book("Book", files = 2, edition = "Illustrated edition, 1911")
        val unsupported = first.acquisitionChoices.first().let { it.copy(isOpenable = false, action = CatalogueAcquisitionAction.NotAvailable(CatalogueUnavailableReason.UnsupportedFormat)) }
        val second = book("Book", id = "second", files = 2)
        val groups = bookFileGroups(listOf(first.copy(acquisitionChoices = listOf(unsupported, first.acquisitionChoices[1])), second))
        assertEquals(listOf("Illustrated edition, 1911", null), groups.map { it.label })
        assertEquals(listOf("EPUB file 1", "EPUB file 2", "EPUB file 3", "EPUB file 4"), groups.flatMap { it.files }.map { it.label ?: "EPUB file ${it.ordinal}" })
        assertEquals(listOf(false, true, false, false), groups.flatMap { it.files }.map { it.best })
        assertFalse(groups.first().files.first().openable)
    }
    @Test fun epub_is_preferred_and_mobi_is_selectable() {
        val publication = book("Book")
        val epub = publication.acquisitionChoices.single()
        val link = epub.link.copy(mediaType = CatalogueMediaType("application", "x-mobipocket-ebook", emptyMap()))
        val mobi = epub.copy(link = link, action = CatalogueAcquisitionAction.Download(link))
        val choices = publication.copy(acquisitionChoices = listOf(mobi, epub))
        val files = bookFileGroups(listOf(choices)).single().files
        assertEquals(listOf(1, 2), files.map { it.ordinal })
        assertTrue(files.all { it.openable })
        assertEquals(epub, files.single { it.best }.choice)
        assertTrue(bookFileGroups(listOf(choices.copy(acquisitionChoices = listOf(mobi)))).single().files.single().best)
    }

    @Test fun a_file_names_its_format_from_the_acquisition_media_type() {
        fun type(type: String?) = book("Book").acquisitionChoices.first().let { choice ->
            val mediaType = type?.split("/")?.let { CatalogueMediaType(it[0], it[1], emptyMap()) }
            BookFile(book("Book"), choice.copy(link = choice.link.copy(mediaType = mediaType)), 1, null, openable = true, best = true).mediaType
        }
        assertEquals("application/pdf", type("application/pdf"))
        assertNull(type(null))
        assertEquals(StringRes.books_media_pdf, catalogueFormatWord("application/pdf"))
        assertEquals(StringRes.books_media_comic, catalogueFormatWord("application/vnd.comicbook+zip"))
        assertEquals(StringRes.books_media_comic, catalogueFormatWord("application/x-cbz"))
        assertNull(catalogueFormatWord("application/x-cbr"))
        assertEquals("CBR", catalogueFormatName("application/vnd.comicbook-rar"))
        assertEquals(StringRes.books_media_epub, catalogueFormatWord("application/epub+zip"))
        assertEquals(StringRes.books_media_epub, catalogueFormatWord("Application/EPUB+zip; charset=utf-8"))
        assertEquals(StringRes.catalogue_format_audiobook, catalogueFormatWord("audio/mpeg"))
        assertNull(catalogueFormatWord("application/x-mobipocket-ebook"))
    }
    @Test fun a_format_parrot_has_no_word_for_keeps_its_own_name() {
        assertEquals("MOBI", catalogueFormatName("application/x-mobipocket-ebook"))
        assertEquals("Kindle (AZW3)", catalogueFormatName("application/vnd.amazon.ebook"))
        assertEquals("Kindle (AZW3)", catalogueFormatName("application/x-azw3"))
        assertEquals("TXT", catalogueFormatName("text/plain"))
        assertEquals("HTML", catalogueFormatName("text/html"))
        assertEquals("FB2", catalogueFormatName("application/x-fictionbook+xml"))
        assertEquals("DOCX", catalogueFormatName("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertEquals("RTF", catalogueFormatName("application/rtf"))
    }
    @Test fun catalogue_labels_are_preserved_without_clamping_and_selection_rejects_unopenable() {
        val publication = book("Book")
        val label = "EPUB3 (E-readers incl. Send-to-Kindle) — the complete illustrated edition"
        val choice = publication.acquisitionChoices.first().let { it.copy(link = it.link.copy(title = text(label))) }
        assertEquals(label, bookFileGroups(listOf(publication.copy(acquisitionChoices = listOf(choice)))).single().files.single().label)
    }
    @Test fun each_blocked_reason_has_the_design_button_policy_and_priority() {
        for (reason in CatalogueUnavailableReason.entries) {
            val p = book("Book", files = 0)
            val link = com.retro99.catalogue.ui.browse.link("provider", href = "https://provider.example/book")
            val blocked = bookBlocked(listOf(p.copy(acquisitionAction = CatalogueAcquisitionAction.OpenProviderPage(link, reason))))!!
            assertEquals(reason, blocked.reason)
            assertEquals(reason !in listOf(CatalogueUnavailableReason.Protected, CatalogueUnavailableReason.UnsupportedFormat), blocked.providerLink != null)
            assertNull(bookBlocked(listOf(p.copy(acquisitionAction = CatalogueAcquisitionAction.NotAvailable(reason))))!!.providerLink)
        }
        val reasons = listOf(CatalogueUnavailableReason.UnsupportedFormat, CatalogueUnavailableReason.Protected, CatalogueUnavailableReason.Borrow, CatalogueUnavailableReason.Subscription, CatalogueUnavailableReason.Sold, CatalogueUnavailableReason.SampleOnly)
        for (index in reasons.indices) {
            val publications = reasons.take(index + 1).map { book("Book", files = 0).copy(acquisitionAction = CatalogueAcquisitionAction.NotAvailable(it)) }
            assertEquals(reasons[index], bookBlocked(publications)!!.reason)
        }
        assertNull(bookBlocked(listOf(book("Book"))))
    }
}
