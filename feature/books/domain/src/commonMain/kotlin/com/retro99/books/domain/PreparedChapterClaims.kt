package com.retro99.books.domain

/**
 * Short leases in Parrot Cloud that stop two of a person's phones preparing the same
 * chapter automatically. A chapter is named by its book and by the relative path its
 * backup uploads to, so "same chapter, same voice settings" is exactly "same cloud copy".
 *
 * Every call answers rather than throws: a call that fails or takes longer than a few
 * seconds comes back as "unreachable", which the caller treats as offline.
 */
interface PreparedChapterClaims {
    /** Takes the chapter for this device, or renews this device's own claim. */
    suspend fun claim(
        libraryBookId: String,
        relativePath: String,
        deviceId: String,
        deviceKind: String?,
    ): PreparedChapterClaimResult

    /** Gives this device's claim back. False when Parrot Cloud could not be reached. */
    suspend fun release(libraryBookId: String, relativePath: String, deviceId: String): Boolean

    /** Other devices' live claims for the book; null when Parrot Cloud could not be reached. */
    suspend fun heldByOthers(libraryBookId: String, deviceId: String): List<PreparedChapterClaim>?
}

sealed interface PreparedChapterClaimResult {
    data class Granted(val secondsLeft: Int) : PreparedChapterClaimResult

    /** Another device holds it; [deviceKind] is "phone", "tablet" or null when unknown. */
    data class Held(val deviceKind: String?, val secondsLeft: Int) : PreparedChapterClaimResult

    /** Not this account's book, no book backup, backups suspended, or too many claims. */
    data object NotAllowed : PreparedChapterClaimResult

    data object Unreachable : PreparedChapterClaimResult
}

/** Another device's live claim on one chapter of a book. */
data class PreparedChapterClaim(
    val relativePath: String,
    val deviceId: String,
    val deviceKind: String?,
    val secondsLeft: Int,
)
