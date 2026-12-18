package com.retro99.books.ui.model

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.SmartField
import com.retro99.books.domain.SmartRule
import com.retro99.books.domain.SmartShelf
import com.retro99.books.domain.SmartValues
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.smartField
import kotlin.time.Instant

private const val DAY_MS = 24 * 60 * 60 * 1000L

/**
 * Whether [book] is on [shelf]: each rule is "<field> is any of <values>" and the shelf needs all
 * of them or any. A shelf with no rules this app knows matches nothing. Names match ignoring case.
 */
internal fun BookUiModel.matchesSmartShelf(
    shelf: SmartShelf,
    userTags: List<String>,
    progression: Double?,
    nowMs: Long,
    mark: BookFinishMark? = null,
    opened: Boolean = false,
    positionAtMillis: Long? = null,
    length: BookLength? = null,
): Boolean {
    val rules = shelf.rules.filter { it.smartField != null && it.values.isNotEmpty() }
    if (rules.isEmpty()) return false
    val matches = { rule: SmartRule -> matchesRule(rule, userTags, progression, nowMs, mark, opened, positionAtMillis, length) }
    return if (shelf.matchAll) rules.all(matches) else rules.any(matches)
}

private fun BookUiModel.matchesRule(
    rule: SmartRule, userTags: List<String>, progression: Double?, nowMs: Long, mark: BookFinishMark?, opened: Boolean,
    positionAtMillis: Long?, length: BookLength?,
): Boolean {
    fun List<String>.hasAny() = any { have -> rule.values.any { it.equals(have, ignoreCase = true) } }
    return when (rule.smartField) {
        SmartField.Author -> authors.hasAny()
        SmartField.Series -> series.map { it.name }.hasAny()
        SmartField.Tag -> userTags.hasAny()
        SmartField.Format -> rule.values.any { value ->
            when (value) {
                SmartValues.FORMAT_EBOOK -> hasEbook
                SmartValues.FORMAT_AUDIOBOOK -> hasAudiobook
                SmartValues.FORMAT_READALOUD -> hasReadaloud
                else -> false
            }
        }
        SmartField.State -> readingState(progression, mark, opened, positionAtMillis, length) in rule.values
        SmartField.Source -> homes.any { home -> home.smartValue in rule.values }
        SmartField.Added -> {
            val added = addedAtMs() ?: return false
            rule.values.any { days -> days.toLongOrNull()?.let { nowMs - added <= it * DAY_MS } == true }
        }
        null -> false
    }
}

/** The shared [BookFinish.state]: Reading is its Started. */
internal fun readingState(
    progression: Double?,
    mark: BookFinishMark? = null,
    opened: Boolean = false,
    positionAtMillis: Long? = null,
    length: BookLength? = null,
): String =
    when (BookFinish.state(progression, mark, opened, positionAtMillis, length)) {
        BookReadingState.NotStarted -> SmartValues.STATE_NOT_STARTED
        BookReadingState.Started -> SmartValues.STATE_READING
        BookReadingState.Finished -> SmartValues.STATE_FINISHED
    }

internal val BookHome.smartValue: String
    get() = when (this) {
        BookHome.ThisDevice -> SmartValues.SOURCE_DEVICE
        BookHome.ParrotCloud -> SmartValues.SOURCE_CLOUD
        BookHome.Storyteller -> SmartValues.SOURCE_STORYTELLER
        BookHome.Audiobookshelf -> SmartValues.SOURCE_ABS
        BookHome.Dropbox -> SmartValues.SOURCE_DROPBOX
    }

private fun BookUiModel.addedAtMs(): Long? {
    val text = dateAdded?.takeIf { it.isNotBlank() } ?: return null
    return (Instant.parseOrNull(text) ?: Instant.parseOrNull(text.take(10) + "T00:00:00Z"))?.toEpochMilliseconds()
}
