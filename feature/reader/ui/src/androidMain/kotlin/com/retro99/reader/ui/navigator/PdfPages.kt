package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.outlineTitle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.readium.r2.navigator.pdf.PdfNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType

/** A PDF shown by Readium's PDF navigator, in Parrot's [PdfPosition] terms (pages are 1-based). */
@OptIn(ExperimentalReadiumApi::class)
internal class PdfPages(
    val navigator: PdfNavigatorFragment<*, *>,
    val publication: Publication,
) {
    val pageCount: Int = publication.pdfPageCount()

    /** Outline entries in reading order, deepest last, as (page, title). */
    private val outline: List<Pair<Int, String>> = publication.tableOfContents.flatten()
        .mapNotNull { link -> link.page()?.let { page -> page to (link.title ?: return@mapNotNull null) } }

    val locators: Flow<LocatorState> = navigator.currentLocator.map { locator ->
        val page = locator.locations.position ?: 1
        PdfPosition.locator(page, pageCount, PdfPosition.outlineTitle(outline, page))
    }

    fun goToPage(page: Int) {
        navigator.go(publication.pdfLocator(page.coerceIn(1, pageCount)), animated = false)
    }

    fun goToPage(position: Int?, totalProgression: Double?) =
        goToPage(PdfPosition.page(position, totalProgression, pageCount))

    /** An outline entry: Readium names its page in the href fragment (`#page=12`). */
    fun goToHref(href: String) {
        val url = Url(href) ?: return
        navigator.go(Link(href = url), animated = false)
    }

    fun next() = navigator.goForward(animated = false)

    fun previous() = navigator.goBackward(animated = false)
}

internal fun Publication.pdfPageCount(): Int = metadata.numberOfPages?.coerceAtLeast(1) ?: 1

/** Readium's locator for 1-based [page] of this PDF publication. */
internal fun Publication.pdfLocator(page: Int): Locator = Locator(
    href = readingOrder.first().url(),
    mediaType = MediaType.PDF,
    locations = Locator.Locations(position = page),
)

private fun List<Link>.flatten(): List<Link> = flatMap { link -> listOf(link) + link.children.flatten() }

private fun Link.page(): Int? = href.toString().substringAfter("#page=", "").toIntOrNull()
