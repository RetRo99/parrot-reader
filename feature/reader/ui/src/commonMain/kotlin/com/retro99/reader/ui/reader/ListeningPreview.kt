package com.retro99.reader.ui.reader

import com.retro99.base.text.percentDecode
import com.retro99.base.text.sameChapterHref
import com.retro99.epub.api.ReadaloudTiming
import com.retro99.epub.api.TimedClip
import com.retro99.epub.api.globalBeginMs
import com.retro99.reader.ui.navigator.splitSentences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

enum class ListeningStartPoint {
    CURRENT_PAGE,
    CHAPTER_START,
    LAST_LISTENING_PLACE,
}

data class ListeningPreview(
    val pageExcerpt: String? = null,
    val chapterExcerpt: String? = null,
    val voiceExcerpt: String? = null,
    val hasPausedPlaceAway: Boolean = false,
    val canStartNarrationFromPage: Boolean = false,
    val pageNarrationPositionMs: Long? = null,
)

data class RecordedListeningReturn(
    val chapterTitle: String?,
    val hasPreciseSync: Boolean,
    val pageNumber: Int? = null,
    internal val chapterHref: String? = null,
)

internal class ListeningNarrationTiming(
    private val timing: ReadaloudTiming,
    chapterHrefs: List<String> = emptyList(),
) {
    private val chapterBoundaryIds = chapterHrefs.groupBy(::normaliseTocHref)
        .mapValues { (_, entries) -> entries.mapNotNull(::tocFragment).toSet() }
    private val resources = timing.clips.filter { it.clipEndMs > it.clipBeginMs }
        .map { clip -> clip.copy(fragmentId = clip.fragmentId?.let(::percentDecode)) }
        .groupBy { normaliseTocHref(it.textHref) }
        .mapValues { (href, clips) -> Resource(clips, clips.pageSyncClips(chapterBoundaryIds[href].orEmpty())) }

    fun resource(href: String): Resource? = resources[normaliseTocHref(href)]
        ?: resources.entries.singleOrNull { sameChapterHref(it.key, href) }?.value

    fun chapterTimeMs(start: TimedClip, place: TimedClip): Long? =
        (timing.globalBeginMs(place) - timing.globalBeginMs(start)).takeIf { it >= 0 }

    data class Resource(val clips: List<TimedClip>, val pageSync: Map<String, TimedClip>)
}

/** A single anchor can mark just a chapter. Reused IDs cannot identify a unique audio start. */
private fun List<TimedClip>.pageSyncClips(chapterBoundaryIds: Set<String>): Map<String, TimedClip> {
    val byFragment = filter { !it.fragmentId.isNullOrBlank() }.groupBy { checkNotNull(it.fragmentId) }
    return byFragment.mapNotNull { (id, entries) -> entries.singleOrNull()?.let { id to it } }.toMap()
        .takeIf { markers ->
            markers.keys.any { it !in chapterBoundaryIds } &&
                markers.values.map { clip -> clip.audioSrc to clip.clipBeginMs }.distinct().size > 1
        }.orEmpty()
}

/** Use the actual sentence and avoid sending a whole paragraph to the player. */
internal fun listeningExcerpt(text: String?): String? {
    val plain = text?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val first = splitSentences(plain).firstOrNull()?.let { plain.substring(it.start, it.end).trim() } ?: plain
    if (first.length <= 140) return first
    return first.take(139).substringBeforeLast(' ', first.take(139)).trimEnd() + "…"
}

internal fun parseListeningSentence(result: String?): String? {
    val raw = result?.trim()?.takeUnless { it.isEmpty() || it == "null" } ?: return null
    return listeningExcerpt(runCatching { Json.decodeFromString<String>(raw) }.getOrDefault(raw))
}

internal fun listeningSentenceScript(elementId: String) = """
    (function() {
        const el = document.getElementById(${JsonPrimitive(elementId)});
        return el?.textContent?.replace(/\s+/g, " ").trim() || null;
    })()
""".trimIndent()

/** An independent underline leaves narration's highlights and saved marks alone. */
internal fun listeningStartUnderlineScript(elementId: String?) = """
    (function() {
        document.querySelector("[data-parrot-listening-start]")?.removeAttribute("data-parrot-listening-start");
        const id = ${elementId?.let(::JsonPrimitive) ?: "null"};
        if (!id) return;
        const el = document.getElementById(id);
        if (!el) return;
        if (!document.getElementById("parrot-listening-start-style")) {
            const style = document.createElement("style");
            style.id = "parrot-listening-start-style";
            style.textContent = "[data-parrot-listening-start] { text-decoration: underline 2px currentColor; text-underline-offset: .22em; }";
            (document.head || document.documentElement).appendChild(style);
        }
        el.setAttribute("data-parrot-listening-start", "");
    })()
""".trimIndent()
