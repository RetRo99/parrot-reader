package com.retro99.reader.data.tts

import com.retro99.reader.data.confirmsEdit
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.reader.data.ask.AskKeyVault
import com.retro99.reader.data.ask.addressHoldsSecret
import com.retro99.reader.data.ask.openAskKey
import com.retro99.reader.data.ask.sealAskKey
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointSettings
import com.retro99.reader.domain.tts.endpoint.SpeechServerKind
import com.retro99.reader.domain.tts.endpoint.speechOrigin
import com.retro99.server.api.AddressSalt
import com.retro99.server.api.DetachedSetup
import com.retro99.server.api.RowIds
import com.retro99.server.api.SourceDefinition
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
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
        /** The id of the row this server is in Parrot Cloud (made once, never changes); null: it predates ids and the row is named by the fingerprint of its address. Never synced. */
        val rowId: String? = null,
        /** A new server whose row was never pushed from here or attached to a pulled one: the one kind a pulled row of the same address may attach to. Never synced. */
        val rowFresh: Boolean = false,
        /** The fingerprint the row holds when it is not this address's: the row moved, and this phone waits for the new address to be typed. Never synced. */
        val movedTo: String? = null,
        /** The address the row is named by while this server has no id and no salt to name it with: an edit made then keeps the old address here (never synced), and the first read with a salt takes its fingerprint as the id. */
        val legacyAddress: String? = null,
        /** The row this server was in when another phone removed it or moved it to another address (QA-BUG-3402): the setup stays as it is, whole, and is not synced until a new address is typed. Never synced. */
        val leftRow: String? = null,
        /** [leftRow] was left because another phone removed the row (not moved it): saving the same address again then pushes the setup as a new row (QA-BUG-3456). Never synced. */
        val leftRemoved: Boolean = false,
        /** The model, voice or kind was changed here and the account has not confirmed it yet (its row back with these values, or a push of them accepted): a row this setup moves to keeps them and gets them pushed, and a pulled row that differs does not replace them (QA-BUG-3457, QA-BUG-3500). Never synced. */
        val unconfirmed: Boolean = false,
    ) {
        override fun toString() = "Record(kind=$kind, baseUrl=$baseUrl, model=$model, voice=$voice)"
    }

    /** What goes to Parrot Cloud: the secret-free part of the record and [fp], the fingerprint of the address; never the address. */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Definition(
        val model: String = "",
        val voice: String = "",
        val kind: String = SpeechServerKind.OPENAI.name,
        /** The fingerprint of the address the row is for (salted per account); a row from before ids has none and is read as the id in its name. */
        @EncodeDefault(EncodeDefault.Mode.NEVER) val fp: String? = null,
    )

    /** The salt of the account signed in here, or null (signed out, or the kept salt is another account's). */
    private fun salt() = AddressSalt.readSignedIn(preferences, profile())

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
            val address = config.baseUrl.trim()
            val row = if (stored == null || stored.baseUrl.isBlank()) Record(rowId = RowIds.newId(), rowFresh = true) else editedRow(stored, address)
            val edited = stored != null && stored.baseUrl.isNotBlank() && SourceDefinition.canonicalUrl(stored.baseUrl.trim()) == SourceDefinition.canonicalUrl(address) && (stored.unconfirmed || stored.model != config.model.trim() || stored.voice != config.voice.trim() || stored.kind != config.kind.name)
            preferences.putObject(recordKey(profile()), row.copy(baseUrl = address, model = config.model.trim(), voice = config.voice.trim(), key = sealed, kind = config.kind.name, unconfirmed = edited))
        }
    }

    /**
     * What an edit does to the row: its id stays (a move is an edit of the same row) and a changed address ends "waits for the new
     * address". A server that never had an id gets the one its row is named by (the fingerprint of the address it had), or a new id when
     * that cannot be named (no salt, or an address that never synced).
     */
    private fun editedRow(old: Record, address: String): Record {
        val changed = SourceDefinition.canonicalUrl(old.baseUrl.trim()) != SourceDefinition.canonicalUrl(address)
        // A new address on a setup its row left is a new setup: it makes its own row, which joins the account's row for that address if there is one.
        if (old.leftRow != null && old.leftRow == ownIdOf(old) && DetachedSetup.savesNewRow(changed, old.leftRemoved)) return Record(rowId = RowIds.newId(), rowFresh = true, leftRow = old.leftRow)
        if (old.rowId != null || !changed) return old.copy(movedTo = old.movedTo.takeUnless { changed })
        val was = (old.legacyAddress ?: old.baseUrl).trim()
        val salt = salt()
        val named = was.isNotBlank() && !addressHoldsSecret(was)
        // No salt yet: the row cannot be named, but it was synced under its old address; keep that address here and never mint an id for it.
        return when {
            named && salt != null -> old.copy(rowId = SourceDefinition.fingerprintOf(was, salt), legacyAddress = null, movedTo = null)
            named -> old.copy(legacyAddress = was, movedTo = null)
            else -> old.copy(rowId = RowIds.newId(), legacyAddress = null, movedTo = null)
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

    /** The fingerprint of the typed address, or null when no server is set up (or its address carries a user name, password or query, or no salt yet). */
    suspend fun fingerprint(): String? = fingerprintOf(preferences.getObject<Record>(recordKey(profile())))

    private fun fingerprintOf(stored: Record?): String? {
        if (stored == null || stored.baseUrl.isBlank() || addressHoldsSecret(stored.baseUrl.trim())) return null
        val salt = salt() ?: return null
        return SourceDefinition.fingerprintOf(stored.baseUrl.trim(), salt)
    }

    /** The row id of [stored]: its own, or the fingerprint of the address its row was named by while it had none (its old one when it was edited with no salt). */
    private fun idOf(stored: Record, ownFp: String): String =
        stored.rowId ?: stored.legacyAddress?.let { salt()?.let { salt -> SourceDefinition.fingerprintOf(it, salt) } } ?: ownFp

    private fun ownIdOf(stored: Record): String? = fingerprintOf(stored)?.let { idOf(stored, it) }

    /** Whether [stored] has left its row ([Record.leftRow]): it keeps everything and takes nothing from the account's row, nor gives it any. */
    private fun hasLeft(stored: Record?) = stored?.leftRow != null && stored.leftRow == ownIdOf(stored)

    /** The id of the row: the server's own id, or the fingerprint of its address while it has none; null when nothing can be named, or the setup has left its row. */
    suspend fun rowId(): String? = preferences.getObject<Record>(recordKey(profile()))?.takeUnless(::hasLeft)?.let(::ownIdOf)

    /** The id of the row this setup left and still has, or null. The account's row of that id is neither taken nor answered. */
    suspend fun leftRow(): String? = preferences.getObject<Record>(recordKey(profile()))?.takeIf(::hasLeft)?.leftRow

    /** The row for Parrot Cloud, or null when no server is set up. */
    suspend fun definition(): Definition? = writes.withLock { definitionOf(preferences.getObject<Record>(recordKey(profile()))) }

    private fun definitionOf(stored: Record?): Definition? {
        if (hasLeft(stored)) return null
        val fp = fingerprintOf(stored) ?: return null
        return Definition(stored!!.model, stored.voice, stored.kind, salt()?.let { SourceDefinition.movedFp(stored.movedTo, it) } ?: fp)
    }

    /** The account holds this server's row: it is no longer new ([Record.rowFresh]). */
    suspend fun markPushed() = writes.withLock {
        val stored = preferences.getObject<Record>(recordKey(profile())) ?: return@withLock
        if (hasLeft(stored)) return@withLock
        // The edit mark is not touched here: it goes on the account's word only ([confirm], applyDefinition).
        val settled = stored.copy(rowFresh = false, leftRow = null, leftRemoved = false)
        if (settled != stored) preferences.putObject(recordKey(profile()), settled)
    }

    /** The server accepted [confirmed] as pushed (with or without a revision): the edit it holds is no longer unconfirmed, a later edit is. */
    suspend fun confirm(confirmed: Definition) = writes.withLock {
        val stored = preferences.getObject<Record>(recordKey(profile())) ?: return@withLock
        if (hasLeft(stored) || !stored.unconfirmed || !confirmsEdit(definitionOf(stored)?.synced(), confirmed.synced())) return@withLock
        preferences.putObject(recordKey(profile()), stored.copy(rowFresh = false, unconfirmed = false))
    }

    private fun Definition.synced(): List<Any> = listOf(model.trim(), voice.trim(), kind)

    /**
     * Takes a row pulled from Parrot Cloud for [rowId]; null: removed on another phone. The row this phone holds (its own id) changes the model, voice and
     * kind, never the address or the key; a row removed or moved to another address is left ([Record.leftRow]): this server stays as it is and stops syncing;
     * a row this phone does not hold attaches once to a new server typed here for the same address (it takes the row's id and settings and keeps
     * its address and key), otherwise it waits and changes nothing.
     * [stillHeld] gets this phone's definition for that row as it is at the write; false: it was saved here since the caller looked,
     * nothing is written and the answer is false (as `AskSettingsStore.applyDefinition`).
     */
    suspend fun applyDefinition(rowId: String, definition: Definition?, stillHeld: (Definition?) -> Boolean = { true }): Boolean = writes.withLock {
        val current = preferences.getObject<Record>(recordKey(profile()))
        val ownFp = fingerprintOf(current)
        val mine = current != null && ownFp != null && idOf(current, ownFp) == rowId
        if (!stillHeld(if (mine) definitionOf(current) else null)) return@withLock false
        if (current == null || ownFp == null) return@withLock true
        // A setup that left its row joins a live row for its own address, whether it is the same row made again or another phone's new one (QA-BUG-3457).
        val rowFp = definition?.fp ?: rowId
        val joining = hasLeft(current)
        // A setup that saved its address again after the row was removed made a row of its own; a live row of the same address from another phone replaces it, and its own row is then removed (QA-BUG-3457, finding 2).
        // A pushed setup moves to another live row of its address with a smaller id; both phones then end on one row (QA-BUG-3500).
        val replacing = !joining && !mine && definition != null && rowFp == ownFp && !current.rowFresh && DetachedSetup.yieldsTo(idOf(current, ownFp), rowId)
        if (joining && (definition == null || !DetachedSetup.joins(true, rowFp, ownFp))) return@withLock true
        // The row this server is in was removed, or moved to another address, on another phone: the setup stays whole and leaves the row (QA-BUG-3402).
        if (!joining && mine && (definition == null || rowFp != ownFp)) {
            preferences.putObject(recordKey(profile()), current.copy(leftRow = rowId, leftRemoved = definition == null))
            return@withLock true
        }
        if (definition == null) return@withLock true
        val base = when {
            joining || replacing -> current.copy(rowId = rowId, rowFresh = false, leftRow = null, leftRemoved = false, movedTo = null)
            mine -> current.copy(movedTo = null)
            current.rowFresh && salt()?.let { SourceDefinition.movedFp(current.movedTo, it) } == null && rowFp == ownFp -> current.copy(rowId = rowId, rowFresh = false, leftRow = null, leftRemoved = false)
            else -> return@withLock true
        }
        // An edit the account has not confirmed stays: on a move to another row the next push sends it there, and a pulled row of this setup's own that differs is not taken over it.
        if (current.unconfirmed && !(mine && confirmsEdit(definitionOf(current)?.synced(), definition.synced()))) {
            preferences.putObject(recordKey(profile()), base)
            return@withLock true
        }
        // The key typed for one request format is not sent in another one a pulled row switches to.
        // A kind this build does not know keeps the key: it is neither sent nor changed here.
        val was = storedKind(base.kind); val now = storedKind(definition.kind)
        val sameKind = was == null || now == null || was == now
        preferences.putObject(recordKey(profile()), base.copy(model = definition.model.trim(), voice = definition.voice.trim(), kind = definition.kind, key = if (sameKind) base.key else "", unconfirmed = false))
        true
    }
}
