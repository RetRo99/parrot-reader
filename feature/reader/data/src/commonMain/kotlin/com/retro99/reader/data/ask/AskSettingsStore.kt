package com.retro99.reader.data.ask

import com.retro99.base.server.ServerAddress
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.reader.domain.ask.AskSettings
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The typed-in AI service. [Preferences] is SecureSettings (Android Keystore-encrypted prefs, left out of every backup rule;
 * iPhone Keychain); on web the key is sealed with a WebCrypto key first ([sealAskKey]). The address, the model and the key are
 * one record, written in one step, so a save is all or nothing; the key never leaves this device but in the request to the typed
 * address. The record is removed with its profile ([com.retro99.user.implementation.UserRegistryImpl]). Keys are per profile;
 * the note about the host is per device.
 */
@Single(binds = [AskSettings::class])
class AskSettingsStore(
    @Provided private val preferences: Preferences,
    @Provided private val users: UserRegistry,
) : AskSettings {

    /** [key] is the stored form: sealed on the web, plain in the encrypted store on Android and iPhone. Never printed. */
    @Serializable
    private data class Service(
        val baseUrl: String = "",
        val model: String = "",
        val key: String = "",
        /** The address and model came from another phone, which had a key: this phone has none yet, so it must be typed (never synced). */
        val keyNeeded: Boolean = false,
    ) {
        override fun toString() = "Service(baseUrl=$baseUrl, model=$model)"
    }

    private fun serviceKey(profile: String) = PreferencesKey.UserScoped(profile, PreferencesKey.AskService.name)
    private fun noticeKey(host: String) = PreferencesKey.UserScoped("device", "AskNoticeAccepted_${host.lowercase()}")
    private fun profile() = users.getActiveProfileIdOrDefault()

    /** One write of the record at a time: a pulled definition is checked and written in one step, never around a save that typed a key. */
    private val writes = Mutex()

    /** How the key is sealed before it is stored; a test swaps it. */
    internal var keyVault: AskKeyVault = AskKeyVault(::sealAskKey, ::openAskKey)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val service: Flow<AskServiceConfig> = users.observeActiveProfile()
        .map { profile -> profile?.id ?: users.getActiveProfileIdOrDefault() }
        .distinctUntilChanged()
        .flatMapLatest { id -> preferences.observeStringOrNull(serviceKey(id)) }
        .map { current() }
        .distinctUntilChanged()

    override suspend fun current(): AskServiceConfig {
        val stored = preferences.getObject<Service>(serviceKey(profile())) ?: Service()
        val key = if (stored.key.isEmpty()) "" else keyVault.open(stored.key)
        return AskServiceConfig(stored.baseUrl, stored.model, key.orEmpty(), keyUnreadable = key == null || stored.keyNeeded && key.isEmpty())
    }

    override suspend fun save(config: AskServiceConfig) {
        val key = config.apiKey.trim()
        // Sealing can fail; it runs before anything is written, and the one write replaces the whole record.
        val sealed = if (key.isEmpty()) "" else keyVault.seal(key)
        writes.withLock { preferences.putObject(serviceKey(profile()), Service(config.baseUrl.trim(), config.model.trim(), sealed)) }
    }

    override suspend fun clear() = writes.withLock { preferences.remove(serviceKey(profile())) }

    /** What Parrot Cloud holds of the service: the address, the model and whether a key was set. Never the key itself (owner decision for 1.0). */
    @Serializable
    internal data class Definition(val baseUrl: String = "", val model: String = "", val hasKey: Boolean = false)

    /** The definition of this profile's service, or null for none (or an address that carries a user name, password or query). */
    internal suspend fun definition(): Definition? {
        val stored = preferences.getObject<Service>(serviceKey(profile()))?.takeIf { it.baseUrl.isNotBlank() } ?: return null
        return Definition(stored.baseUrl.trim(), stored.model.trim(), stored.key.isNotEmpty() || stored.keyNeeded).takeIf { !addressHoldsSecret(it.baseUrl) }
    }

    /**
     * Takes a pulled definition (null: removed on another phone). What is stored here stays only for the same address: a saved key must
     * never follow a changed address to a host the person did not type it for. A key this phone lacks is flagged, not guessed.
     * [stillHeld] gets this phone's definition as it is at the write; false from it: saved here since the caller looked, so nothing is
     * written and the answer is false (a service and key typed in that moment are never replaced by the pulled row).
     */
    internal suspend fun applyDefinition(definition: Definition?, stillHeld: (Definition?) -> Boolean = { true }): Boolean = writes.withLock {
        if (!stillHeld(definition())) return@withLock false
        val local = preferences.getObject<Service>(serviceKey(profile()))
        // A service whose address is secret-shaped is not synced, so it is local only: no pull and no tombstone replaces or clears it.
        if (local != null && local.baseUrl.isNotBlank() && addressHoldsSecret(local.baseUrl)) return@withLock true
        if (definition == null) {
            preferences.remove(serviceKey(profile()))
            return@withLock true
        }
        val kept = local?.key?.takeIf { local.baseUrl.trim() == definition.baseUrl }.orEmpty()
        val next = Service(definition.baseUrl, definition.model, kept, keyNeeded = definition.hasKey && kept.isEmpty())
        if (next != local) preferences.putObject(serviceKey(profile()), next)
        true
    }

    override fun noticeAccepted(host: String): Flow<Boolean> = preferences.observeBoolean(noticeKey(host))

    override suspend fun acceptNotice(host: String) = preferences.putBoolean(noticeKey(host), true)
}

/** Seals the key before it is stored: a no-op where the secret store is already encrypted (Android, iPhone), AES-GCM under a non-extractable WebCrypto key on the web. */
internal expect suspend fun sealAskKey(key: String): String

internal expect suspend fun openAskKey(sealed: String): String?

/** Whether this platform seals the key itself ("wc1:" on the web); Android and iPhone keep their own encrypted preferences and store it plain there. */
internal expect val askKeyIsSealed: Boolean

/** Seals and opens the stored form of the key. */
internal class AskKeyVault(seal: suspend (String) -> String, val open: suspend (String) -> String?) {
    /** Kotlin/Wasm raises a rejected promise as JsException, a Throwable that is not an Exception: the save screens catch Exception. */
    val seal: suspend (String) -> String = { value ->
        try {
            seal(value)
        } catch (failure: Exception) {
            throw failure
        } catch (failure: Throwable) {
            throw IllegalStateException(failure.message ?: "Could not seal the key", failure)
        }
    }
}

/** A user name or password in the address, a query or fragment, or a token-like path segment: such an address is never sent to Parrot Cloud. */
internal fun addressHoldsSecret(url: String): Boolean = ServerAddress.holdsSecret(url)
