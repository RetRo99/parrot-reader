package com.retro99.hardcover

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.decodeStoredObject
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.observeObject
import com.retro99.preferences.api.putObject
import com.retro99.user.api.UserRegistry
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** This device's Hardcover state for the active profile. */
data class HardcoverLocal(
    val connected: Boolean = false,
    /** Hardcover turned the saved token down. */
    val expired: Boolean = false,
    val username: String? = null,
    val enabled: Boolean = true,
    val lastSentAtMillis: Long? = null,
)

/**
 * [Preferences] is SecureSettings (Android Keystore-encrypted prefs, excluded from backups; iPhone Keychain); on web the token is
 * sealed with a WebCrypto key first. The token and the account are per profile and never synced or logged. The match and rating of
 * a book ([HardcoverLink]) sync with the book in Parrot Cloud; what was sent ([HardcoverPush]) stays on this phone.
 */
@Single
class HardcoverStore(
    @Provided private val preferences: Preferences,
    @Provided private val users: UserRegistry,
    private val open: suspend (String) -> String? = { openHardcoverToken(it) },
    private val seal: suspend (String) -> String = { sealHardcoverToken(it) },
) {
    private val pushLock = SynchronizedObject()
    private val latestConnects = mutableMapOf<String, ConnectAttempt>()

    @Serializable
    private data class Settings(
        val expired: Boolean = false,
        val username: String? = null,
        val accountId: Long? = null,
        val lastSentAt: Long? = null,
    )

    @Serializable
    private data class SavedToken(val sealed: String, val accountId: Long, val username: String?)

    internal class Connection(
        val profileId: String,
        val owner: HardcoverPush.RatingOwner?,
        val storedValue: String,
        val sealed: String,
    )

    internal class ConnectAttempt(val profileId: String)

    private fun tokenKey(profileId: String) = PreferencesKey.UserScoped(profileId, "HardcoverToken")
    private fun settingsKey(profileId: String) = PreferencesKey.UserScoped(profileId, "Hardcover")
    private fun pushKey(profileId: String, bookUuid: String) =
        PreferencesKey.UserScoped(profileId, PreferencesKey.HardcoverPush(bookUuid).name)
    internal fun profile() = users.getActiveProfileIdOrDefault()
    private fun settings(profileId: String = profile()) = preferences.getObject<Settings>(settingsKey(profileId)) ?: Settings()

    private fun ratingOwner(profileId: String): HardcoverPush.RatingOwner? {
        val accountId = preferences.getObject<SavedToken>(tokenKey(profileId))?.accountId ?: settings(profileId).accountId
        return accountId?.let { HardcoverPush.RatingOwner(profileId, it) }
    }

    private fun update(change: (Settings) -> Settings) = synchronized(pushLock) {
        val profileId = profile()
        preferences.putObject(settingsKey(profileId), change(settings(profileId)))
    }

    internal fun connection(profileId: String = profile()): Connection? = synchronized(pushLock) {
        val stored = preferences.getStringOrNull(tokenKey(profileId)) ?: return@synchronized null
        val saved = decodeStoredObject<SavedToken>(stored)
        val owner = (saved?.accountId ?: settings(profileId).accountId)?.let { HardcoverPush.RatingOwner(profileId, it) }
        Connection(profileId, owner, stored, saved?.sealed ?: stored)
    }

    internal fun isCurrent(connection: Connection): Boolean = synchronized(pushLock) { matches(connection) }

    private fun matches(connection: Connection): Boolean {
        if (profile() != connection.profileId) return false
        val raw = preferences.getStringOrNull(tokenKey(connection.profileId)) ?: return false
        if (raw != connection.storedValue) return false
        val accountId = decodeStoredObject<SavedToken>(raw)?.accountId ?: settings(connection.profileId).accountId
        return accountId == connection.owner?.accountId
    }

    private val activeProfile = users.observeActiveProfile().map { it?.id ?: profile() }

    @OptIn(ExperimentalCoroutinesApi::class)
    val local: Flow<HardcoverLocal> = activeProfile
        .flatMapLatest { profileId ->
            combine(
                preferences.observeStringOrNull(tokenKey(profileId)),
                preferences.observeObject<Settings>(settingsKey(profileId)),
                preferences.observeBoolean(PreferencesKey.HardcoverEnabled, true),
            ) { token, settings, enabled ->
                val stored = settings ?: Settings()
                HardcoverLocal(
                    connected = token != null,
                    expired = token != null && stored.expired,
                    username = decodeStoredObject<SavedToken>(token)?.username ?: stored.username.takeIf { token != null },
                    enabled = enabled,
                    lastSentAtMillis = stored.lastSentAt,
                )
            }
        }
        .catch { emit(HardcoverLocal()) }

    /** The token; null when none is saved. A saved token that cannot be opened any more (web: the browser lost its key) marks it expired, so the screen asks for a new one. */
    suspend fun token(): String? = connection()?.let { token(it) }

    internal suspend fun token(connection: Connection): String? {
        val token = open(connection.sealed)
        return synchronized(pushLock) {
            if (!matches(connection)) return@synchronized null
            val settings = settings(connection.profileId)
            if (token == null && !settings.expired) {
                preferences.putObject(settingsKey(connection.profileId), settings.copy(expired = true))
            }
            token
        }
    }

    internal fun beginConnect(): ConnectAttempt = synchronized(pushLock) {
        ConnectAttempt(profile()).also { latestConnects[it.profileId] = it }
    }

    internal fun requireLatestConnect(attempt: ConnectAttempt) = synchronized(pushLock) {
        checkConnectAttempt(attempt)
    }

    private fun checkConnectAttempt(attempt: ConnectAttempt) {
        if (latestConnects[attempt.profileId] !== attempt) {
            throw CancellationException("A newer Hardcover connection attempt replaced this one")
        }
    }

    internal fun endConnect(attempt: ConnectAttempt): Unit = synchronized(pushLock) {
        if (latestConnects[attempt.profileId] === attempt) latestConnects.remove(attempt.profileId)
    }

    internal suspend fun sealToken(token: String): String = seal(token)

    /** Saves a validated connection only while its originating profile still owns the latest attempt. */
    internal fun saveToken(attempt: ConnectAttempt, sealed: String, account: HardcoverAccount) = synchronized(pushLock) {
        checkConnectAttempt(attempt)
        val profileId = attempt.profileId
        val before = settings(profileId)
        val previousId = preferences.getObject<SavedToken>(tokenKey(profileId))?.accountId ?: before.accountId
        if (previousId != null && previousId != account.id) clearPushes(profileId)
        // The token and its owner persist together, including across a process exit.
        preferences.putObject(tokenKey(profileId), SavedToken(sealed, account.id, account.username))
        preferences.putObject(settingsKey(profileId), before.copy(expired = false, username = account.username, accountId = account.id))
    }

    /** Forgets the token, the expired mark and when something was last sent; keeps the matches and ratings. */
    internal fun forget(profileId: String) = synchronized(pushLock) {
        val settings = settings(profileId)
        val accountId = preferences.getObject<SavedToken>(tokenKey(profileId))?.accountId ?: settings.accountId
        preferences.remove(tokenKey(profileId))
        preferences.putObject(settingsKey(profileId), settings.copy(expired = false, lastSentAt = null, accountId = accountId))
    }

    /** Marks [connection]'s profile expired, only while that connection is still the active one (a profile switch must not hand the mark to another). */
    internal fun setExpired(connection: Connection) = updateIfCurrent(connection) { it.copy(expired = true) }

    internal fun setLastSent(connection: Connection, atMillis: Long) = updateIfCurrent(connection) { it.copy(lastSentAt = atMillis) }

    private fun updateIfCurrent(connection: Connection, change: (Settings) -> Settings) = synchronized(pushLock) {
        if (matches(connection)) preferences.putObject(settingsKey(connection.profileId), change(settings(connection.profileId)))
    }

    fun setEnabled(enabled: Boolean) = preferences.putBoolean(PreferencesKey.HardcoverEnabled, enabled)

    fun link(bookUuid: String): HardcoverLink? = preferences.getObject<HardcoverLink>(PreferencesKey.HardcoverLink(bookUuid))

    fun observeLink(bookUuid: String): Flow<HardcoverLink?> = preferences.observeObject<HardcoverLink>(PreferencesKey.HardcoverLink(bookUuid))

    fun saveLink(bookUuid: String, link: HardcoverLink) = preferences.putObject(PreferencesKey.HardcoverLink(bookUuid), link)

    internal fun match(bookUuid: String, hit: HardcoverBookHit) = synchronized(pushLock) {
        val profileId = profile()
        val rating = link(bookUuid)?.takeIf { it.bookId == hit.bookId }?.rating
        saveLink(bookUuid, HardcoverLink(hit.bookId, hit.editionId, hit.title, hit.pages, rating))
        val before = push(bookUuid, profileId).takeIf { it.bookId == hit.bookId }
        savePush(bookUuid, profileId, before?.copy(status = null, page = null) ?: HardcoverPush())
    }

    @OptIn(ExperimentalUuidApi::class)
    internal fun editRating(bookUuid: String, rating: Double?) = synchronized(pushLock) {
        val link = link(bookUuid) ?: return@synchronized
        val profileId = profile()
        val before = push(bookUuid, profileId).takeIf { it.bookId == link.bookId } ?: HardcoverPush(bookId = link.bookId)
        val edit = ratingOwner(profileId)?.let { HardcoverPush.RatingEdit(Uuid.random().toString(), rating, it) }
        savePush(bookUuid, profileId, before.copy(ratingEdit = edit))
        saveLink(bookUuid, link.copy(rating = rating))
    }

    fun removeLink(bookUuid: String) = synchronized(pushLock) {
        val profileId = profile()
        preferences.remove(PreferencesKey.HardcoverLink(bookUuid))
        // A later relink must not revive a legacy pending action after an explicit unlink.
        if (preferences.getStringOrNull(PreferencesKey.HardcoverPush(bookUuid)) != null) {
            savePush(bookUuid, profileId, HardcoverPush())
        } else {
            preferences.remove(pushKey(profileId, bookUuid))
        }
    }

    /** The books with a confirmed match. This portable association retains its existing key. */
    fun linkedBooks(): List<String> = preferences.keyNames().filter { it.startsWith(LINK_PREFIX) }.map { it.removePrefix(LINK_PREFIX) }.sorted()

    fun push(bookUuid: String): HardcoverPush = push(bookUuid, profile())

    internal fun push(bookUuid: String, profileId: String): HardcoverPush =
        preferences.getObject<HardcoverPush>(pushKey(profileId, bookUuid))
            ?: legacyPush(preferences.getObject(PreferencesKey.HardcoverPush(bookUuid)), ratingOwner(profileId))
            ?: HardcoverPush()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observePush(bookUuid: String): Flow<HardcoverPush?> = activeProfile.flatMapLatest { profileId ->
        combine(
            preferences.observeObject<HardcoverPush>(pushKey(profileId, bookUuid)),
            preferences.observeObject<HardcoverPush>(PreferencesKey.HardcoverPush(bookUuid)),
        ) { local, legacy -> local ?: legacyPush(legacy, ratingOwner(profileId)) }
    }

    fun savePush(bookUuid: String, push: HardcoverPush) = savePush(bookUuid, profile(), push)

    private fun savePush(bookUuid: String, profileId: String, push: HardcoverPush) =
        preferences.putObject(pushKey(profileId, bookUuid), push)

    /** Legacy records can contain another account's history alongside this account's explicit edit. */
    private fun legacyPush(raw: HardcoverPush?, owner: HardcoverPush.RatingOwner?): HardcoverPush? {
        raw ?: return null
        val edit = raw.ratingEdit?.takeIf { it.owner == owner }
        // Unowned history still requires the exact remote entry check before it has any authority.
        if (raw.ratingOwner == null || raw.ratingOwner == owner) return raw.copy(ratingEdit = edit)
        return edit?.let { HardcoverPush(bookId = raw.bookId, ratingEdit = it) }
    }

    internal fun ratingState(bookUuid: String, bookId: Long, connection: Connection): HardcoverPush? = synchronized(pushLock) {
        if (!matches(connection) || link(bookUuid)?.bookId != bookId) return@synchronized null
        push(bookUuid, connection.profileId).takeIf { it.bookId == bookId } ?: HardcoverPush(bookId = bookId)
    }

    internal fun completePush(bookUuid: String, sent: HardcoverPush, editId: String?, connection: Connection) = synchronized(pushLock) {
        if (!matches(connection) || link(bookUuid)?.bookId != sent.bookId) return@synchronized
        val profileId = connection.profileId
        val pending = push(bookUuid, profileId).takeIf { it.bookId == sent.bookId }?.ratingEdit
        savePush(bookUuid, profileId, sent.copy(ratingEdit = pending?.takeUnless { it.id == editId }))
    }

    private fun clearPushes(profileId: String) {
        val scopedPrefix = pushKey(profileId, "").name
        val keys = preferences.keyNames().toList()
        keys.filter { it.startsWith(scopedPrefix) }.forEach { preferences.remove(PreferencesKey.Named(it)) }
        for (name in keys.filter { it.startsWith(PUSH_PREFIX) }) {
            val key = PreferencesKey.Named(name)
            val legacy = preferences.getObject<HardcoverPush>(key) ?: continue
            val edit = legacy.ratingEdit?.takeUnless { it.owner.profileId == profileId }
            if (legacy.ratingOwner?.profileId == profileId) {
                if (edit == null) preferences.remove(key)
                else preferences.putObject(key, HardcoverPush(bookId = legacy.bookId, ratingEdit = edit))
            } else if (edit != legacy.ratingEdit) {
                preferences.putObject(key, legacy.copy(ratingEdit = edit))
            }
            // The replacement account starts fresh without deleting unowned history for other profiles.
            if (legacy.ratingOwner == null) savePush(name.removePrefix(PUSH_PREFIX), profileId, HardcoverPush())
        }
    }

    private companion object {
        const val LINK_PREFIX = "HardcoverLink:"
        const val PUSH_PREFIX = "HardcoverPush:"
    }
}

/** Android and iPhone: identity, [Preferences] already encrypts. Web: AES-GCM, key not extractable. */
internal expect suspend fun sealHardcoverToken(token: String): String

/** Null when the sealed value can no longer be opened (web: the browser lost the key). */
internal expect suspend fun openHardcoverToken(sealed: String): String?
