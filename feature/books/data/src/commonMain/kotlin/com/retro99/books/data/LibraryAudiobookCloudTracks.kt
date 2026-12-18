package com.retro99.books.data

import com.retro99.database.api.cloudfiles.CloudBookFileEntity

/** The track extensions Parrot Cloud takes (supabase/migrations/20261018120000_parrot_cloud_library_audiobooks.sql). */
val PARROT_CLOUD_TRACK_EXTENSIONS = setOf("mp3", "m4a", "m4b", "mp4", "flac", "ogg", "opus", "wav")

private val TRACK_PATH = Regex("""^audio/(\d{4})\.[a-z0-9]+$""")
private val COUNTED_FILE_NAME = Regex("""^\d{4}-of-(\d{4})\.[a-z0-9]+$""")

/** `audio/0004.mp3` is track 4 (counted from 1); null for any other path. */
fun audiobookTrackNumber(relativePath: String): Int? =
    TRACK_PATH.matchEntire(relativePath)?.groupValues?.get(1)?.toInt()?.takeIf { it > 0 }

/**
 * Track [number] of a book of [count] tracks, as its Parrot Cloud file name (`0004-of-0012.mp3`).
 * Every track row carries the count, so a device without the book knows when it is whole.
 */
fun audiobookCloudFileName(number: Int, count: Int, extension: String): String =
    "${number.toString().padStart(4, '0')}-of-${count.toString().padStart(4, '0')}.$extension"

/**
 * An audiobook's track rows still in Parrot Cloud, in path order: a `deleting` row is the
 * server's echo of a delete and no longer part of the book (M1, N2).
 */
fun List<CloudBookFileEntity>.audiobookTrackRows(): List<CloudBookFileEntity> =
    filter { row -> row.mediaType == "audiobook" && row.relativePath.startsWith("audio/") && row.status != "deleting" }
        .sortedBy { row -> row.relativePath }

/** The track count these Parrot Cloud rows carry in their file names; null when none does. */
fun List<CloudBookFileEntity>.storedAudiobookTrackCount(): Int? =
    mapNotNull { row -> row.carriedTrackCount() }.maxOrNull()?.takeIf { it > 0 }

private fun CloudBookFileEntity.carriedTrackCount(): Int? = COUNTED_FILE_NAME.matchEntire(fileName)?.groupValues?.get(1)?.toInt()

/**
 * Whole: one version of [count] tracks. Every available row that carries a count carries [count]
 * (a row with none, from an earlier test build, is taken at [count]), and the available rows are
 * tracks 1..[count], each once, none above.
 */
fun List<CloudBookFileEntity>.holdsWholeAudiobook(count: Int?): Boolean {
    if (count == null || count <= 0) return false
    val available = filter { row -> row.status == "available" }
    // 0001..0010-of-0010 beside 0011..0012-of-0012 is two versions, not one book of 12 (M2).
    if (available.any { row -> row.carriedTrackCount().let { it != null && it != count } }) return false
    val numbers = available.mapNotNull { row -> audiobookTrackNumber(row.relativePath) }
    // audio/0004.mp3 beside audio/0004.m4a: which one is track 4 is not known.
    if (numbers.size != numbers.toSet().size) return false
    return numbers.toSet() == (1..count).toSet()
}
