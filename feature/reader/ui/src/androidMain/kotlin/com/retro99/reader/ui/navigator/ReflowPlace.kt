package com.retro99.reader.ui.navigator

import com.retro99.base.text.sameChapterHref
import com.retro99.server.api.TextAnchor
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

internal fun currentCapture(observed: Locator, current: Locator): Boolean =
    observed.href == current.href && observed.locations.progression == current.locations.progression &&
        observed.locations.position == current.locations.position

internal fun canRestorePlace(captured: Locator, current: Locator, held: Boolean, releasedAt: Locator?): Boolean =
    held || currentCapture(captured, current) || (releasedAt != null && currentCapture(releasedAt, current))

/** A tap can retain the old anchor only if it did not move the page. */
internal fun touchPage(start: Locator?, end: Locator?, moved: Boolean): Locator? =
    end?.takeIf { !moved && start != null && currentCapture(start, it) }

internal data class ReflowCapture(
    val locator: Locator,
    val anchor: TextAnchor,
    val selector: String?,
    val pageAnchor: PageAnchor?,
)

/**
 * The place a reflowing reader goes back to: [locator] with the words first on the page. Where
 * the words repeat (a refrain, near identical paragraphs) Readium's text search lands on the
 * first copy, so [cssSelector], the element the page starts in, is kept too and the search runs
 * inside it (Readium reads the selector only when text.highlight is set).
 */
internal fun reflowPlaceLocator(locator: Locator, anchor: TextAnchor, cssSelector: String?): Locator =
    locator.copy(
        locations = if (cssSelector == null) locator.locations
        else locator.locations.copy(otherLocations = locator.locations.otherLocations + ("cssSelector" to cssSelector)),
        text = Locator.Text(
            before = anchor.before.ifEmpty { null },
            highlight = anchor.after.split(" ").take(PLACE_WORDS).joinToString(" "),
        ),
    )

/** The progression to save for a page: the [kept] place's while a reflow holds it ([isHeld]), else the reported one. */
internal fun savedProgression(rawProgression: Double?, kept: Locator?, isHeld: Boolean): Double? =
    kept?.takeIf { isHeld }?.locations?.progression ?: rawProgression

/** A reflowable EPUB with one reading resource can advance within its first Readium position. */
internal fun Publication.bookProgressFor(href: String, progression: Double?, reportedTotal: Double?): Double? {
    val onlyResource = readingOrder.singleOrNull()?.href?.toString()
    return if (metadata.layout != Layout.FIXED && onlyResource != null && sameChapterHref(onlyResource, href)) {
        progression ?: reportedTotal
    } else {
        reportedTotal
    }
}
