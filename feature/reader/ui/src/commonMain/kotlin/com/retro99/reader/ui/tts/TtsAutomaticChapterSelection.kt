package com.retro99.reader.ui.tts

import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlin.math.ceil

const val TTS_AUTOMATIC_HISTORY_WINDOW_MS = 7L * 24 * 60 * 60 * 1_000

/** Activity rows older than this are purged when the selector runs (plan, "Not answered" 10). */
const val PREPARE_ACTIVITY_RETENTION_MS = 14L * 24 * 60 * 60 * 1_000

internal const val TTS_AUTOMATIC_MAX_BOOKS = 3
private const val DAY_MS = 24.0 * 60 * 60 * 1_000

/**
 * A book moved forward in the past 7 days on any of the person's phones (plan, B1), merged from
 * every phone's activity row.
 */
data class TtsActiveBook(
    val bookId: String,
    val serverId: String,
    /** The current chapter: the newest row's. */
    val chapterHref: String,
    val lastActiveAtMs: Long,
    val listened: Boolean,
    /** Chapter files entered forward inside the window, from every phone. */
    val entries: List<PrepareActivityEntry>,
    /** Newest chapter entry of the book on any phone; what lifts an × suppression. */
    val latestEntryAtMs: Long,
)

data class TtsAutomaticBook(
    val bookId: String,
    val readingOrderHrefs: List<String>,
    val ineligibleHrefs: Set<String> = emptySet(),
)

data class TtsAutomaticCandidate(
    val bookId: String,
    val href: String,
    val checkpointAtMillis: Long,
    val systemVoiceIdentity: TtsSystemVoiceIdentity?,
    /** How many chapters this book gets ahead (B2). */
    val ahead: Int,
)

/** Other phones' rows count only while a cloud link is active (B3). */
fun visiblePrepareActivity(
    rows: List<PrepareActivityEntity>,
    ownDeviceId: String,
    signedIn: Boolean,
): List<PrepareActivityEntity> = if (signedIn) rows else rows.filter { it.deviceId == ownDeviceId }

/** The never-listened gate's input: the synced flag, or signed out this phone's own (B1). */
fun listenedWithDeviceVoice(settings: ReaderSettingsDomainModel, signedIn: Boolean): Boolean =
    if (signedIn) settings.hasListenedWithDeviceVoice || settings.deviceVoiceListenedHere else settings.deviceVoiceListenedHere

/** Active books, newest activity first; empty when the person never listened with a device voice. */
fun chooseActiveBooks(
    rows: List<PrepareActivityEntity>,
    nowMillis: Long,
    ownDeviceId: String,
    signedIn: Boolean,
    hasListenedWithDeviceVoice: Boolean,
): List<TtsActiveBook> {
    if (!hasListenedWithDeviceVoice) return emptyList()
    val since = nowMillis - TTS_AUTOMATIC_HISTORY_WINDOW_MS
    val visible = visiblePrepareActivity(rows, ownDeviceId, signedIn)
    return visible
        .filter { it.lastActiveAtMs >= since }
        .groupBy(PrepareActivityEntity::bookId)
        .map { (bookId, bookRows) ->
            val newest = bookRows.maxBy(PrepareActivityEntity::lastActiveAtMs)
            TtsActiveBook(
                bookId = bookId,
                serverId = newest.serverId,
                chapterHref = newest.chapterHref,
                lastActiveAtMs = newest.lastActiveAtMs,
                listened = bookRows.any { (it.lastListenedAtMs ?: Long.MIN_VALUE) >= since },
                entries = bookRows.flatMap { it.entered }.filter { it.enteredAtMs >= since },
                latestEntryAtMs = latestChapterEntryAt(visible, bookId),
            )
        }
        .sortedByDescending(TtsActiveBook::lastActiveAtMs)
}

/** The newest chapter entry in [bookId] on any phone in [rows]; 0 when there is none. */
fun latestChapterEntryAt(rows: List<PrepareActivityEntity>, bookId: String): Long =
    rows.filter { it.bookId == bookId }.flatMap { it.entered }.maxOfOrNull { it.enteredAtMs } ?: 0L

/**
 * What a removal stores: the later of the removal time and the newest entry known then, so only a
 * chapter entered after the removal lifts it, not an older one that syncs in later (plan, "Not answered" 5).
 */
fun automaticSuppressionCheckpoint(rows: List<PrepareActivityEntity>, bookId: String, removedAtMs: Long): Long =
    maxOf(removedAtMs, latestChapterEntryAt(rows, bookId))

/** The book's current chapter: the chapter of its newest row on any phone in [rows]. */
fun currentChapterOf(rows: List<PrepareActivityEntity>, bookId: String): String? =
    rows.filter { it.bookId == bookId }.maxByOrNull { it.lastActiveAtMs }?.chapterHref

/**
 * The pace rule (B2): distinct files of this phone's reading order entered forward in the
 * window, over the days since the first of them (1..7), doubled and rounded up into 1..5.
 * Below two files the pace is unknown: 3 for a listened book, 1 for one only read.
 */
fun chaptersAhead(book: TtsActiveBook, readingOrderHrefs: List<String>, nowMillis: Long): Int {
    val files = readingOrderHrefs.mapTo(hashSetOf(), String::resourceFile)
    val since = nowMillis - TTS_AUTOMATIC_HISTORY_WINDOW_MS
    val entries = book.entries.filter { it.enteredAtMs >= since && it.chapterHref.resourceFile() in files }
    val count = entries.distinctBy { it.chapterHref.resourceFile() }.size
    if (count < 2) return if (book.listened) 3 else 1
    val days = ((nowMillis - entries.minOf { it.enteredAtMs }) / DAY_MS).coerceIn(1.0, 7.0)
    return ceil(2 * count / days).toInt().coerceIn(1, 5)
}

fun chooseAutomaticChapterCandidates(
    activeBooks: List<TtsActiveBook>,
    books: List<TtsAutomaticBook>,
    nowMillis: Long,
    systemVoiceIdentity: TtsSystemVoiceIdentity?,
): List<TtsAutomaticCandidate> {
    val currentBooks = books.associateBy(TtsAutomaticBook::bookId)
    val since = nowMillis - TTS_AUTOMATIC_HISTORY_WINDOW_MS
    val ranked = activeBooks
        .filter { it.lastActiveAtMs >= since && it.bookId in currentBooks }
        .sortedByDescending(TtsActiveBook::lastActiveAtMs)
        .take(TTS_AUTOMATIC_MAX_BOOKS)

    return ranked.flatMap { active ->
        val book = currentBooks.getValue(active.bookId)
        val chapterHrefs = book.readingOrderHrefs.distinctBy(String::resourceFile)
        val currentIndex = chapterHrefs.indexOfFirst { it.resourceFile() == active.chapterHref.resourceFile() }
        if (currentIndex < 0) return@flatMap emptyList()
        val ineligible = book.ineligibleHrefs.mapTo(hashSetOf(), String::resourceFile)
        val ahead = chaptersAhead(active, chapterHrefs, nowMillis)
        chapterHrefs.drop(currentIndex + 1)
            .asSequence()
            .filterNot { href -> href.resourceFile() in ineligible }
            .take(ahead)
            .map { href -> TtsAutomaticCandidate(active.bookId, href, active.lastActiveAtMs, systemVoiceIdentity, ahead) }
            .toList()
    }
}

/** Purges activity past retention, then reads what is left (plan, "Not answered" 10). */
suspend fun PrepareActivityDatabase.forSelection(nowMillis: Long): List<PrepareActivityEntity> {
    purgeOlderThan(nowMillis - PREPARE_ACTIVITY_RETENTION_MS)
    return getAll()
}

/**
 * The job an automatic chapter gets: always this phone's current voice settings, never the
 * voice an activity row was heard with (plan, B3 and "Not answered" 3).
 */
internal fun automaticJobIdentity(
    bookId: String,
    serverId: String?,
    chapterHref: String,
    settings: ReaderSettingsDomainModel,
    modelVersion: (String?) -> String?,
) = TtsPreparationJobIdentity(
    bookId = bookId,
    serverId = serverId,
    chapterHref = chapterHref,
    voiceId = settings.ttsVoiceId,
    modelVersion = modelVersion(settings.ttsVoiceId),
    // Hundredths of the coerced rate, as a manual request makes them, so both share one folder.
    rateHundredths = (TtsSpeechRate.coerce(settings.ttsRate) * 100).toInt(),
    pitchHundredths = (settings.ttsPitch * 100).toInt(),
)

/**
 * Whether unattended preparation (next chapters while the phone charges) may use [voiceId]. The reader's own speech server never
 * does: every sentence is a request that may cost the reader money, so only a chapter the reader asks for goes there. The own
 * voice (recorded) is made on request only, too.
 */
internal fun automaticPreparationAllowed(voiceId: String?): Boolean = !voiceId.isEndpointVoice() && !voiceId.isOwnVoice()

/**
 * Whether the pack of an automatic job's voice is there: the downloaded packs by the caller's questions. The speech server's voice has
 * no pack and is never installed for unattended work, even while the server is set up (second guard behind [automaticPreparationAllowed]).
 */
internal fun automaticPackInstalled(
    pack: NeuralVoicePackage?,
    kokoro: () -> Boolean,
    supertonic: () -> Boolean,
    piperArtur: () -> Boolean,
): Boolean = when (pack) {
    NeuralVoicePackage.KOKORO -> kokoro()
    NeuralVoicePackage.SUPERTONIC -> supertonic()
    NeuralVoicePackage.PIPER_SL_ARTUR -> piperArtur()
    NeuralVoicePackage.ENDPOINT -> false
    null -> false
}

/** Whether the Listening sheet offers "Parrot will now prepare your next chapters": not for a voice unattended preparation never uses. */
internal fun showsAutoPrepareNotice(isNarration: Boolean, settingsShowIt: Boolean, voiceId: String?): Boolean =
    !isNarration && settingsShowIt && automaticPreparationAllowed(voiceId)

internal fun automaticVoiceKind(voiceId: String?): TtsPreparationVoiceKind =
    if (voiceId.neuralVoicePackage() != null) TtsPreparationVoiceKind.NEURAL else TtsPreparationVoiceKind.SYSTEM

internal fun shouldSuppressAutomaticCandidate(candidateCheckpointAt: Long, removedAtCheckpoint: Long): Boolean =
    candidateCheckpointAt <= removedAtCheckpoint

private fun String.resourceFile(): String = substringBefore('#').trimStart('/')
