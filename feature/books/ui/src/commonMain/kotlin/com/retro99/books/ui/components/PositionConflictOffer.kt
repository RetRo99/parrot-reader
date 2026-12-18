package com.retro99.books.ui.components

import com.retro99.base.progressPercentOf
import androidx.compose.runtime.Composable
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookLength
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.base.ui.compose.relativeTimeText
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.server.api.PositionOrigin
import com.retro99.server.api.ServerRegistry
import com.retro99.sync.domain.ObservedTime
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.position_conflict_chapter_labelled
import resources.translations.position_conflict_chapter_only
import resources.translations.position_conflict_percent_word
import kotlin.math.floor

/**
 * One candidate of a position conflict, ready to be shown on a card: the percentage,
 * the chapter, the "where and when" line and which side is newer (spec §3).
 */
data class PositionOffer(
    /** The percentage as text without the "%": "66", or "65.9" when two positions need it. */
    val percent: String,
    val chapter: String?,
    /** "This phone · 12 minutes ago", "Storyteller · 3 hours ago", "Pixel Tablet · ...". */
    val whereWhen: String?,
    /** The newer position: it is listed first and carries the "Latest" pill. */
    val isLatest: Boolean,
)

/** The display name of the source behind the remote candidate: the server's own name —
 * never "Storyteller (Storyteller)", never the word "Server" (spec §4).
 */
suspend fun conflictSourceName(
    serverId: String,
    registry: ServerRegistry?,
): String = when (serverId) {
    LOCAL_SERVER_ID, PARROT_CLOUD_SERVER_ID -> "Parrot Cloud"
    else -> registry?.getServer(serverId)?.name.orEmpty()
}

/**
 * What the "local" card calls its source. A position pulled from the cloud (origin Remote) is stored
 * here but was read elsewhere: it carries that device's name, or the server's, never this device.
 */
fun localPositionSource(position: PositionDomainModel, thisDeviceName: String, serverName: String): String =
    if (position.origin == PositionOrigin.Remote) position.deviceName?.takeIf { it.isNotBlank() } ?: serverName
    else thisDeviceName

@Composable
fun positionOffer(
    position: PositionDomainModel,
    /** The source's display name; ignored when the position stored a device name. */
    whereName: String?,
    isLatest: Boolean,
    /** From [positionPercentTexts], so two cards shown together never read alike. */
    percent: String,
    /** False keeps [whereName] even when the position recorded a device name (this device). */
    preferDeviceName: Boolean = true,
): PositionOffer = PositionOffer(
    percent = percent,
    chapter = conflictChapterLine(position),
    whereWhen = listOfNotNull(
        when {
            !preferDeviceName -> whereName?.takeIf { it.isNotBlank() }
            else -> position.deviceName?.takeIf { it.isNotBlank() } ?: whereName?.takeIf { it.isNotBlank() }
        },
        position.observedAt?.let { observed ->
            ObservedTime.toEpochMillis(observed)?.let { relativeTimeText(it) }
        },
    ).takeIf { it.isNotEmpty() }?.joinToString(" · "),
    isLatest = isLatest,
)

/** "Chapter 8, The Crossing", or the chapter title alone, or "Chapter 8" (spec §3, line 2). */
@Composable
private fun conflictChapterLine(position: PositionDomainModel): String? {
    val title = position.locatorTitle?.takeIf { it.isNotBlank() }
    val chapterNumber = position.chapterIndex?.plus(1)
    return when {
        chapterNumber != null && !title.isNullOrBlank() ->
            stringResource(StringRes.position_conflict_chapter_labelled, chapterNumber, title)
        chapterNumber != null ->
            stringResource(StringRes.position_conflict_chapter_only, chapterNumber)
        else -> title
    }
}

/** Spoken line 1: "78 percent", never "78%" (§Accessibility). */
@Composable
fun positionPercentSpoken(percent: String): String =
    stringResource(StringRes.position_conflict_percent_word, percent)

/**
 * Whole-book percent for cards: progression by heart, audiobook whole-book time as fallback,
 * shown as [BookFinish.shownPercent] with the copy's [length] (the licence left out).
 */
fun displayPercentOf(position: PositionDomainModel, length: BookLength? = null): Int =
    BookFinish.shownPercent(rawFraction(position), length)

/** When the position's real reading happened, in epoch milliseconds; null when missing. */
fun positionObservedMillis(position: PositionDomainModel): Long? =
    position.observedAt?.let { ObservedTime.toEpochMillis(it) }

/**
 * The two percentages of positions shown together, as text without the "%": the story share
 * ([BookFinish.storyProgression] with the copy's [length]) with the fewest decimals (0, 1 or 2)
 * that make them differ, the same number for both; the raw fractions when both are in the back matter.
 */
fun positionPercentTexts(first: Double, second: Double, length: BookLength? = null): Pair<String, String> {
    val storyFirst = BookFinish.storyProgression(first, length) ?: first
    val storySecond = BookFinish.storyProgression(second, length) ?: second
    // Two places both in the back matter share the story's 100%: the raw fractions tell them apart.
    val inBackMatter = storyFirst == storySecond && first != second
    val shownFirst = if (inBackMatter) first else storyFirst
    val shownSecond = if (inBackMatter) second else storySecond
    for (decimals in 0..2) {
        val texts = percentText(shownFirst, decimals) to percentText(shownSecond, decimals)
        if (texts.first != texts.second) return texts
    }
    val decimals = if (shownFirst == shownSecond) 0 else 2
    return percentText(shownFirst, decimals) to percentText(shownSecond, decimals)
}

/** The percentages of two positions of the copy with [length] shown together. */
fun positionPercentTexts(
    first: PositionDomainModel,
    second: PositionDomainModel,
    length: BookLength? = null,
): Pair<String, String> = positionPercentTexts(rawFraction(first), rawFraction(second), length)

private fun percentText(fraction: Double, decimals: Int): String {
    // Whole numbers floor as every single percentage does ([progressPercentOf]); decimals cut too, so 65.99 never reads 66.0.
    if (decimals == 0) return progressPercentOf(fraction).toString()
    var scale = 1L
    repeat(decimals) { scale *= 10 }
    val scaled = floor(fraction.coerceIn(0.0, 1.0) * 100 * scale + 1e-9).toLong()
    return "${scaled / scale}.${(scaled % scale).toString().padStart(decimals, '0')}"
}

/** The position's raw whole-book fraction, as saved, before the story share. */
private fun rawFraction(position: PositionDomainModel): Double = (
    position.totalProgression
        ?: position.progression
        ?: position.bookTimeMs?.let { bookTime ->
            position.totalDurationMs?.takeIf { duration -> duration > 0L }
                ?.let { duration -> bookTime.toDouble() / duration }
        }
        ?: 0.0
    )
