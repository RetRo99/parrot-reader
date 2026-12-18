package com.retro99.reader.ui.tts

import com.retro99.reader.ui.reader.normaliseTocHref
import com.retro99.reader.ui.reader.preparedChapterLabel
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import resources.translations.Res
import resources.translations.reader_tts_chapter_range
import resources.translations.reader_tts_chapter_range_more
import resources.translations.reader_tts_prepared_chapter_progress
import resources.translations.reader_tts_preparing_task_starting
import resources.translations.reader_tts_preparing_task_title
import resources.translations.reader_tts_preparing_task_title_chapter

/**
 * A chapter file's name, from its Contents entries: one entry names it, several make a
 * range (the designer's answer 6, see [preparedChapterLabel]).
 */
internal fun chapterTitlesByHref(
    contents: List<Pair<String, String>>,
    range: (String, String) -> String,
    more: (String, Int) -> String,
): Map<String, String> = contents.map { (href, _) -> normaliseTocHref(href) }.distinct()
    .mapNotNull { file -> preparedChapterLabel(contents, file, range, more)?.let { label -> file to label } }
    .toMap()

/**
 * A string resource read once with its own placeholders kept, so code that cannot suspend
 * (a notification, iOS's task title, a label lambda) fills it in later in the app's language.
 */
class FillableString(private val template: String) {
    fun fill(vararg args: Any): String =
        args.foldIndexed(template) { index, text, arg -> text.replace("%${index + 1}\$s", arg.toString()) }

    companion object {
        /** [count] placeholders, `%1$s` or `%1$d` alike, come back as `%1$s` for [fill]. */
        suspend fun load(resource: StringResource, count: Int = 0): FillableString =
            FillableString(getString(resource, *Array(count) { index -> "%${index + 1}\$s" }))
    }
}

/** "<first> – <last>" and "<first> and <n> more", from the app's strings, for [chapterTitlesByHref]. */
class ChapterRangeWords(private val rangeWords: FillableString, private val moreWords: FillableString) {
    fun range(first: String, last: String): String = rangeWords.fill(first, last)

    fun more(first: String, count: Int): String = moreWords.fill(first, count)

    companion object {
        suspend fun load() = ChapterRangeWords(
            FillableString.load(Res.string.reader_tts_chapter_range, 2),
            FillableString.load(Res.string.reader_tts_chapter_range_more, 2),
        )
    }
}

/** iOS's continued-processing task (the "Preparing …" sheet), in the app's language. */
class PreparationTaskWords(
    private val plainTitle: String,
    private val namedTitle: FillableString,
    val starting: String,
    private val progressWords: FillableString,
) {
    fun title(chapterTitle: String?): String =
        chapterTitle?.takeIf { it.isNotEmpty() }?.let { title -> namedTitle.fill(title) } ?: plainTitle

    fun progress(done: Long, total: Long): String = progressWords.fill(done, total)

    companion object {
        /** values/strings.xml's English (PreparationTaskWordsLoadTest keeps them equal), until [load] has read the app's. */
        val ENGLISH = PreparationTaskWords(
            plainTitle = "Preparing chapter audio",
            namedTitle = FillableString("Preparing %1\$s"),
            starting = "Starting",
            progressWords = FillableString("%1\$s of %2\$s audio parts"),
        )

        suspend fun load() = PreparationTaskWords(
            plainTitle = getString(Res.string.reader_tts_preparing_task_title),
            namedTitle = FillableString.load(Res.string.reader_tts_preparing_task_title_chapter, 1),
            starting = getString(Res.string.reader_tts_preparing_task_starting),
            progressWords = FillableString.load(Res.string.reader_tts_prepared_chapter_progress, 2),
        )
    }
}
