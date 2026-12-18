package com.retro99.reader.ui.m4b

import kotlinx.serialization.Serializable

/** One chapter marker in the finished file. */
data class M4bChapterMark(val title: String, val startMs: Long)

/** What the file says about itself. [narrator] is "Parrot · <voice name>". */
data class M4bMetadata(val title: String, val authors: List<String>, val narrator: String)

fun m4bNarrator(voiceName: String?): String = if (voiceName.isNullOrBlank()) "Parrot" else "Parrot · ${voiceName.trim()}"

/** A chapter that has audio: its title (null when Contents has none) and the length of its audio. */
data class M4bChapterAudio(val title: String?, val durationMs: Long)

/**
 * The chapter list from the chapters' audio, in order: each starts where the one before ended.
 * A chapter with no audio gets no marker; an untitled one is "Chapter N" (N counts the chapters
 * that have audio, so the list in a player reads 1, 2, 3 without gaps).
 */
fun buildM4bChapterMarks(chapters: List<M4bChapterAudio>, untitled: (Int) -> String = { "Chapter $it" }): List<M4bChapterMark> {
    var start = 0L
    var number = 0
    val marks = mutableListOf<M4bChapterMark>()
    for (chapter in chapters) {
        if (chapter.durationMs <= 0) continue
        number++
        marks += M4bChapterMark(chapter.title?.trim()?.takeIf { it.isNotEmpty() } ?: untitled(number), start)
        start += chapter.durationMs
    }
    return marks
}

/** The file's AAC rate: prepared audio is 48 kbit/s mono. */
const val M4B_BYTES_PER_SECOND = 6_000L

data class M4bEstimate(val audioMs: Long, val sizeBytes: Long, val workMs: Long?)

/**
 * Before starting: the audio is [characters] at [audioMsPerCharacter] (measured for this voice, else
 * [DEFAULT_AUDIO_MS_PER_CHARACTER], about 15 characters a second at normal speed); the work is only what is
 * not prepared yet ([unpreparedCharacters]) at [workMsPerCharacter], null when this voice has not been measured.
 */
fun estimateM4b(
    characters: Long,
    unpreparedCharacters: Long,
    audioMsPerCharacter: Double?,
    workMsPerCharacter: Double?,
): M4bEstimate {
    val audioMs = (characters * (audioMsPerCharacter ?: DEFAULT_AUDIO_MS_PER_CHARACTER)).toLong()
    return M4bEstimate(
        audioMs = audioMs,
        sizeBytes = audioMs * M4B_BYTES_PER_SECOND / 1_000,
        workMs = workMsPerCharacter?.let { (unpreparedCharacters * it).toLong() },
    )
}

private const val DEFAULT_AUDIO_MS_PER_CHARACTER = 67.0

/** Where the finished file goes. */
@Serializable
sealed interface M4bOutput {
    @Serializable data object SaveToDevice : M4bOutput
    @Serializable data object Share : M4bOutput
    @Serializable data class Upload(val serverId: String, val libraryId: String, val folderId: String, val folderPath: String) : M4bOutput
}

/**
 * What survives a kill: the job's request. The chapter audio is on disk and in the preparation queue, so
 * a restart asks for the first chapter that is not ready and goes on; nothing else is kept.
 */
@Serializable
data class M4bJobState(
    val bookId: String,
    val serverId: String?,
    val title: String,
    val authors: List<String>,
    val output: M4bOutput,
    val coverUrl: String? = null,
)

/** The chapters still to prepare, in order, given which hrefs are ready: resume = the same list after a kill. */
fun m4bChaptersToPrepare(hrefs: List<String>, ready: Set<String>): List<String> = hrefs.filter { it !in ready }

/** Upload refused up front: [permission] Missing is said plainly, Unknown goes on (the server decides). */
fun m4bUploadRefused(permission: com.retro99.server.api.DetailsEditPermission): Boolean =
    permission == com.retro99.server.api.DetailsEditPermission.Missing

/** The job's request on disk, so a killed run can be taken up again; null when there is none or it cannot be read. */
object M4bJobFile {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    fun encode(state: M4bJobState): String = json.encodeToString(M4bJobState.serializer(), state)
    fun decode(text: String?): M4bJobState? = text?.let { runCatching { json.decodeFromString(M4bJobState.serializer(), it) }.getOrNull() }
}

/** What the job shows from its first moment, before any work: so the foreground service never sees the last job's end. */
fun m4bStartState(bookId: String): com.retro99.books.domain.audiobook.AudiobookMakeProgress =
    com.retro99.books.domain.audiobook.AudiobookMakeProgress.Working(bookId, com.retro99.books.domain.audiobook.AudiobookStep.Preparing, 0, 1)

/** The foreground service runs only while a job is working. */
fun m4bServiceRuns(progress: com.retro99.books.domain.audiobook.AudiobookMakeProgress): Boolean =
    progress is com.retro99.books.domain.audiobook.AudiobookMakeProgress.Working

/** The file's atoms hold 32-bit offsets: a file this big (with room for the chapters) is refused, not written wrong. */
fun m4bFitsInThirtyTwoBits(fileLength: Long, extraBytes: Long): Boolean = fileLength + extraBytes < 0xFFFF_FFFFL
