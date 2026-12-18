package com.retro99.saved.data.readwise

import com.retro99.database.api.readwise.ReadwiseSentDatabase
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.observeObject
import com.retro99.preferences.api.putObject
import com.retro99.saved.domain.readwise.ReadwiseHighlight
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.domain.readwise.ReadwiseStore
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Instant

/**
 * [Preferences] is SecureSettings (Android Keystore-encrypted prefs, excluded from backups;
 * iPhone Keychain); on web the token is sealed with a WebCrypto key first ([sealReadwiseToken]).
 * Keys are per profile; the first-send notice is per device. Never synced, never logged.
 */
@Single(binds = [ReadwiseStore::class])
class ReadwiseLocalStore(
    @Provided private val preferences: Preferences,
    @Provided private val users: UserRegistry,
    @Provided private val sentDatabase: ReadwiseSentDatabase,
) : ReadwiseStore {

    @Serializable
    private data class Settings(
        val expired: Boolean = false,
        val lastSentAt: String? = null,
        val lastSentCount: Int = 0,
    )

    private fun tokenKey(profileId: String) = PreferencesKey.UserScoped(profileId, "ReadwiseToken")
    private fun settingsKey(profileId: String) = PreferencesKey.UserScoped(profileId, "Readwise")
    private fun profile() = users.getActiveProfileIdOrDefault()
    private fun settings() = preferences.getObject<Settings>(settingsKey(profile())) ?: Settings()
    private fun update(change: (Settings) -> Settings) = preferences.putObject(settingsKey(profile()), change(settings()))

    @OptIn(ExperimentalCoroutinesApi::class)
    override val local: Flow<ReadwiseLocal> = users.observeActiveProfile()
        .map { profile -> profile?.id ?: users.getActiveProfileIdOrDefault() }
        .flatMapLatest { profileId ->
            combine(
                preferences.observeStringOrNull(tokenKey(profileId)),
                preferences.observeObject<Settings>(settingsKey(profileId)),
                preferences.observeBoolean(PreferencesKey.ReadwiseNoticeAccepted),
                sentDatabase.observeSent().catch { emit(emptyMap()) },
            ) { token, settings, notice, sent ->
                val stored = settings ?: Settings()
                ReadwiseLocal(
                    connected = token != null,
                    expired = token != null && stored.expired,
                    noticeAccepted = notice,
                    lastSentAt = stored.lastSentAt?.let(Instant::parse),
                    lastSentCount = stored.lastSentCount,
                    sent = sent,
                )
            }
        }
        .catch { emit(ReadwiseLocal()) }

    override suspend fun token(): String? = preferences.getStringOrNull(tokenKey(profile()))?.let { openReadwiseToken(it) }

    override suspend fun saveToken(token: String) {
        preferences.putString(tokenKey(profile()), sealReadwiseToken(token))
        update { it.copy(expired = false) }
    }

    override suspend fun forget() {
        preferences.remove(tokenKey(profile()))
        update { it.copy(expired = false) }
    }

    override suspend fun setExpired() = update { it.copy(expired = true) }

    override suspend fun acceptNotice() = preferences.putBoolean(PreferencesKey.ReadwiseNoticeAccepted, true)

    override suspend fun markSent(highlights: List<ReadwiseHighlight>, at: Instant) =
        sentDatabase.markSent(highlights.associate { it.id to it.bookKey }, at.toEpochMilliseconds())

    override suspend fun setLastSent(at: Instant, count: Int) =
        update { it.copy(lastSentAt = at.toString(), lastSentCount = count) }
}

/** Android and iPhone: identity, [Preferences] already encrypts. Web: AES-GCM, key not extractable. */
internal expect suspend fun sealReadwiseToken(token: String): String

/** Null when the sealed value can no longer be opened (web: the browser lost the key). */
internal expect suspend fun openReadwiseToken(sealed: String): String?
