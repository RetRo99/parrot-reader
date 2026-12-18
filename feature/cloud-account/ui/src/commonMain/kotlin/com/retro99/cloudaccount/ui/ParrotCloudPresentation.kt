package com.retro99.cloudaccount.ui

import com.retro99.base.network.isNetworkFailureText
import com.retro99.sync.domain.SyncStatus
import kotlin.time.Instant

internal fun isStorageAlmostFull(used: Long, quota: Long): Boolean = quota > 0 && used.toDouble() / quota > 0.9
internal fun isStorageOverLimit(used: Long, quota: Long): Boolean = quota > 0 && used > quota

internal fun canConfirmDeletion(text: String): Boolean = text == "DELETE"

internal fun syncProgress(status: SyncStatus.Running): Float? {
    val bytes = status.totalBytes
    val items = status.totalItems
    return when {
        bytes != null && bytes > 0 -> status.bytesTransferred.toDouble().div(bytes).toFloat()
        items != null && items > 0 -> status.completedItems.toFloat() / items
        else -> null
    }?.coerceIn(0f, 1f)
}

internal fun elapsedSyncMinutes(timestamp: String?, now: Instant): Long? = timestamp?.let {
    runCatching { (now - Instant.parse(it)).inWholeMinutes.coerceAtLeast(0) }.getOrNull()
}


internal enum class SyncFailureKind { Network, Timeout, Quota, Authentication, AccountSuspended, DailyLimit, StorageLimit, Other }
internal fun syncFailureKind(raw: String): SyncFailureKind {
    val error = raw.lowercase()
    return when {
        // Server refusals (P0001 messages) come first: "sync_daily_quota_exceeded" also contains "quota".
        "cloud_account_suspended" in error -> SyncFailureKind.AccountSuspended
        "sync_daily_quota_exceeded" in error -> SyncFailureKind.DailyLimit
        "cloud_account_storage_limit" in error -> SyncFailureKind.StorageLimit
        "timeout" in error || "timed out" in error -> SyncFailureKind.Timeout
        isNetworkFailureText(error) -> SyncFailureKind.Network
        "quota" in error || "storage full" in error -> SyncFailureKind.Quota
        "unauthorized" in error || "not authenticated" in error || "jwt" in error -> SyncFailureKind.Authentication
        else -> SyncFailureKind.Other
    }
}

/** Refusals the server will repeat until something changes on its side or in the account; retrying now cannot help. */
internal fun isServerSyncRefusal(raw: String): Boolean = syncFailureKind(raw) in setOf(
    SyncFailureKind.AccountSuspended,
    SyncFailureKind.DailyLimit,
    SyncFailureKind.StorageLimit,
)
