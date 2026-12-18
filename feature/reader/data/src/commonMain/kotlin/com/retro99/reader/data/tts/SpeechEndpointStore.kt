package com.retro99.reader.data.tts

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.reader.data.ask.AskKeyVault
import com.retro99.reader.data.ask.openAskKey
import com.retro99.reader.data.ask.sealAskKey
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointSettings
import com.retro99.reader.domain.tts.endpoint.SpeechServerKind
import com.retro99.reader.domain.tts.endpoint.speechOrigin
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The typed-in speech server, kept exactly like "Ask this book"'s service: [Preferences] is SecureSettings (Android Keystore-encrypted,
 * left out of every backup rule; iPhone Keychain), the key is sealed first on the web, address, model, voice and key are one record
 * written in one step, per profile; the note about the origin (scheme, host, port) is per device. The key never leaves this device but in the request to the
 * typed address, and never goes to Parrot Cloud: only [Definition] does (see [SpeechEndpointDefinitions]).
 */
@Single(binds = [SpeechEndpointSettings::class])
class SpeechEndpointStore(
    @Provided private val preferences: Preferences,
    @Provided private val users: UserRegistry,
) : SpeechEndpointSettings {

    /** [key] is the stored form: sealed on the web, plain in the encrypted store on Android and iPhone. Never printed. */
    @Serializable
    private data class Record(
        val baseUrl: String = "", val model: String = "", val voice: String = "", val key: String = "",
        val kind: String = SpeechServerKind.OPENAI.name,
    ) {
        override fun toString() = "Record(kind=$kind, baseUrl=$baseUrl, model=$model, voice=$voice)"
    }

    /** What goes to Parrot Cloud: the secret-free part of the record. */
    @Serializable
    data class Definition(val baseUrl: String = "", val model: String = "", val voice: String = "", val kind: String = SpeechServerKind.OPENAI.name)

    /** One writer at a time, so a pulled row's check-and-write cannot interleave with a save or a clear. */
    private val writes = Mutex()

    private fun recordKey(profile: String) = PreferencesKey.UserScoped(profile, PreferencesKey.SpeechEndpoint.name)
    private fun noticeKey(origin: String) = PreferencesKey.UserScoped("device", "SpeechEndpointNoticeAccepted_${origin.lowercase()}")
    private fun profile() = users.getActiveProfileIdOrDefault()

    // Older records used OpenAI when the kind was omitted. A blank field carries the same meaning.
    private fun storedKind(name: String): SpeechServerKind? =
        if (name.isBlank()) SpeechServerKind.OPENAI else SpeechServerKind.entries.firstOrNull { it.name == name }

    /** How the key is sealed before it is stored; a test swaps it. */
    internal var keyVault: AskKeyVault = AskKeyVault(::sealAskKey, ::openAskKey)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val config: Flow<SpeechEndpointConfig> = users.observeActiveProfile()
        .map { profile -> profile?.id ?: users.getActiveProfileIdOrDefault() }
        .distinctUntilChanged()
        .flatMapLatest { id -> preferences.observeStringOrNull(recordKey(id)) }
        .map { current() }
        .distinctUntilChanged()

    override suspend fun current(): SpeechEndpointConfig {
        val stored = preferences.getObject<Record>(recordKey(profile())) ?: Record()
        // Keep newer kinds verbatim for sync without offering a voice this build cannot use.
        val kind = storedKind(stored.kind) ?: return SpeechEndpointConfig(fromNewerApp = true)
        val key = if (stored.key.isEmpty()) "" else keyVault.open(stored.key)
        return SpeechEndpointConfig(stored.baseUrl, stored.model, stored.voice, key.orEmpty(), keyUnreadable = key == null, kind = kind)
    }

    override suspend fun save(config: SpeechEndpointConfig, keyTyped: Boolean) {
        var key = config.apiKey.trim()
        // The key stored for one origin is never carried to another by an edit that did not type it.
        if (!keyTyped && key.isNotEmpty()) {
            val previous = current()
            if (key == previous.apiKey.trim() && previous.origin != config.origin) key = ""
        }
        // Sealing can fail; it runs before anything is written, and the one write replaces the whole record.
        val sealed = if (key.isEmpty()) "" else keyVault.seal(key)
        writes.withLock {
            // A kind this build does not know is a newer app's definition (kept for sync); the form shows it empty, so a save would silently replace it.
            val stored = preferences.getObject<Record>(recordKey(profile()))
            check(stored == null || storedKind(stored.kind) != null) { "This server was set up by a newer version of Parrot; update the app to change it" }
            preferences.putObject(recordKey(profile()), Record(config.baseUrl.trim(), config.model.trim(), config.voice.trim(), sealed, config.kind.name))
        }
    }

    /** A removed server asks again: its origin's accepted-notice flag goes with the record. */
    override suspend fun clear() = writes.withLock { clearLocked() }

    private suspend fun clearLocked() {
        val record = preferences.getObject<Record>(recordKey(profile()))
        preferences.remove(recordKey(profile()))
        record?.let { speechOrigin(it.baseUrl) }?.let { preferences.remove(noticeKey(it)) }
    }

    override fun noticeAccepted(origin: String): Flow<Boolean> = preferences.observeBoolean(noticeKey(origin))

    override suspend fun isNoticeAccepted(origin: String): Boolean = noticeAccepted(origin).first()

    override suspend fun acceptNotice(origin: String) = preferences.putBoolean(noticeKey(origin), true)

    /** The row for Parrot Cloud, or null when no server is set up. */
    suspend fun definition(): Definition? {
        val stored = preferences.getObject<Record>(recordKey(profile())) ?: return null
        if (stored.baseUrl.isBlank()) return null
        return Definition(stored.baseUrl, stored.model, stored.voice, stored.kind)
    }

    /**
     * Takes a row pulled from Parrot Cloud; null removes the server. The key stays only while the address is the same one it was
     * typed for: a row that moves the server must never carry the old key to a new address.
     * [stillHeld] gets this phone's definition as it is at the write; false: it was saved here since the caller looked, nothing is
     * written and the answer is false (as `AskSettingsStore.applyDefinition`).
     */
    suspend fun applyDefinition(definition: Definition?, stillHeld: (Definition?) -> Boolean = { true }): Boolean = writes.withLock {
        if (!stillHeld(definition())) return@withLock false
        if (definition == null) { clearLocked(); return@withLock true }
        val current = preferences.getObject<Record>(recordKey(profile())) ?: Record()
        val sameAddress = current.baseUrl.trim().trimEnd('/') == definition.baseUrl.trim().trimEnd('/')
        // A server that moved to another origin asks again there, and the old origin's accepted note goes.
        speechOrigin(current.baseUrl)?.takeIf { it != speechOrigin(definition.baseUrl) }?.let { preferences.remove(noticeKey(it)) }
        preferences.putObject(recordKey(profile()), Record(
            definition.baseUrl.trim(), definition.model.trim(), definition.voice.trim(),
            if (sameAddress) current.key else "", definition.kind,
        ))
        true
    }
}
