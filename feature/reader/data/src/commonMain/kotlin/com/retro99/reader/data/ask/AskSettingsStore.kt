package com.retro99.reader.data.ask

import com.retro99.reader.data.confirmsEdit
import com.retro99.base.server.ServerAddress
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.reader.domain.ask.AskSettings
import com.retro99.server.api.AddressSalt
import com.retro99.server.api.DetachedSetup
import com.retro99.server.api.RowIds
import com.retro99.server.api.SourceDefinition
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
        /** The id of the row this service is in Parrot Cloud (made once, never changes); null: it predates ids and the row is named by the fingerprint of its address. Never synced. */
        val rowId: String? = null,
        /** A new service whose row was never pushed from here or attached to a pulled one: the one kind a pulled row of the same address may attach to. Never synced. */
        val rowFresh: Boolean = false,
        /** The fingerprint the row holds when it is not this address's: the row moved, and this phone waits for the new address to be typed. Never synced. */
        val movedTo: String? = null,
        /** The address the row is named by while this server has no id and no salt to name it with: an edit made then keeps the old address here (never synced), and the first read with a salt takes its fingerprint as the id. */
        val legacyAddress: String? = null,
        /** The row this service was in when another phone removed it or moved it to another address (QA-BUG-3402): the setup stays as it is, whole, and is not synced until a new address is typed. Never synced. */
        val leftRow: String? = null,
        /** [leftRow] was left because another phone removed the row (not moved it): saving the same address again then pushes the setup as a new row (QA-BUG-3456). Never synced. */
        val leftRemoved: Boolean = false,
        /** The model was changed here and the account has not confirmed it yet (its row back with these values, or a push of them accepted): a row this setup moves to keeps this phone's model and gets it pushed, and a pulled row that differs does not replace it (QA-BUG-3457, QA-BUG-3500). Never synced. */
        val unconfirmed: Boolean = false,
    ) {
        override fun toString() = "Service(baseUrl=$baseUrl, model=$model)"
    }

    private fun serviceKey(profile: String) = PreferencesKey.UserScoped(profile, PreferencesKey.AskService.name)
    private fun noticeKey(host: String) = PreferencesKey.UserScoped("device", "AskNoticeAccepted_${host.lowercase()}")
    private fun profile() = users.getActiveProfileIdOrDefault()

    /** The salt of the account signed in here, or null (signed out, or the kept salt is another account's). */
    private fun salt() = AddressSalt.readSignedIn(preferences, profile())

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
        writes.withLock {
            val old = preferences.getObject<Service>(serviceKey(profile()))
            val address = config.baseUrl.trim()
            val row = if (old == null || old.baseUrl.isBlank()) Service(rowId = RowIds.newId(), rowFresh = true) else editedRow(old, address)
            val edited = old != null && old.baseUrl.isNotBlank() && sameAddress(old.baseUrl, address) && (old.unconfirmed || old.model != config.model.trim())
            preferences.putObject(serviceKey(profile()), row.copy(baseUrl = address, model = config.model.trim(), key = sealed, keyNeeded = false, unconfirmed = edited))
        }
    }

    private fun sameAddress(a: String, b: String) = SourceDefinition.canonicalUrl(a.trim()) == SourceDefinition.canonicalUrl(b)

    /**
     * What an edit does to the row: its id stays (a move is an edit of the same row) and a changed address ends "waits for the new
     * address". A service that never had an id gets the one its row is named by (the fingerprint of the address it had), or a new id when
     * that cannot be named (no salt, or an address that never synced).
     */
    private fun editedRow(old: Service, address: String): Service {
        val changed = SourceDefinition.canonicalUrl(old.baseUrl.trim()) != SourceDefinition.canonicalUrl(address)
        // A new address on a setup its row left is a new setup: it makes its own row, which joins the account's row for that address if there is one.
        if (old.leftRow != null && old.leftRow == ownIdOf(old) && DetachedSetup.savesNewRow(changed, old.leftRemoved)) return Service(rowId = RowIds.newId(), rowFresh = true, leftRow = old.leftRow)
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

    /** A removed service removes its own row, and only its own: the record goes, and the next sync pushes the removal of that row id. */
    override suspend fun clear() = writes.withLock { preferences.remove(serviceKey(profile())) }

    /** What Parrot Cloud holds of the service: the model and whether a key was set, and [fp], the fingerprint of the address. Never the address and never the key. */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    internal data class Definition(
        val model: String = "",
        val hasKey: Boolean = false,
        /** The fingerprint of the address the row is for (salted per account); a row from before ids has none and is read as the id in its name. */
        @EncodeDefault(EncodeDefault.Mode.NEVER) val fp: String? = null,
    )

    /** The fingerprint of the address this profile typed, or null for none (or an address that carries a user name, password or query, or no salt yet). */
    internal suspend fun fingerprint(): String? = fingerprintOf(preferences.getObject<Service>(serviceKey(profile())))

    private fun fingerprintOf(stored: Service?): String? {
        if (stored == null || stored.baseUrl.isBlank() || addressHoldsSecret(stored.baseUrl.trim())) return null
        val salt = salt() ?: return null
        return SourceDefinition.fingerprintOf(stored.baseUrl.trim(), salt)
    }

    /** The row id of [stored]: its own, or the fingerprint of the address its row was named by while it had none (its old one when it was edited with no salt). */
    private fun idOf(stored: Service, ownFp: String): String =
        stored.rowId ?: stored.legacyAddress?.let { salt()?.let { salt -> SourceDefinition.fingerprintOf(it, salt) } } ?: ownFp

    private fun ownIdOf(stored: Service): String? = fingerprintOf(stored)?.let { idOf(stored, it) }

    /** Whether [stored] has left its row ([Service.leftRow]): it keeps everything and takes nothing from the account's row, nor gives it any. */
    private fun hasLeft(stored: Service?) = stored?.leftRow != null && stored.leftRow == ownIdOf(stored)

    /** The id of this profile's row: its own id, or the fingerprint of its address while it has none; null when nothing can be named, or the setup has left its row. */
    internal suspend fun rowId(): String? = preferences.getObject<Service>(serviceKey(profile()))?.takeUnless(::hasLeft)?.let(::ownIdOf)

    /** The id of the row this setup left and still has, or null. The account's row of that id is neither taken nor answered. */
    internal suspend fun leftRow(): String? = preferences.getObject<Service>(serviceKey(profile()))?.takeIf(::hasLeft)?.leftRow

    /** The definition of this profile's service, or null for none (or an address that carries a user name, password or query). */
    internal suspend fun definition(): Definition? = writes.withLock { definitionOf(preferences.getObject<Service>(serviceKey(profile()))) }

    private fun definitionOf(stored: Service?): Definition? {
        if (hasLeft(stored)) return null
        val fp = fingerprintOf(stored) ?: return null
        return Definition(stored!!.model.trim(), stored.key.isNotEmpty() || stored.keyNeeded, salt()?.let { SourceDefinition.movedFp(stored.movedTo, it) } ?: fp)
    }

    /** The account holds this service's row: it is no longer new ([Service.rowFresh]). */
    internal suspend fun markPushed() = writes.withLock {
        val stored = preferences.getObject<Service>(serviceKey(profile())) ?: return@withLock
        if (hasLeft(stored)) return@withLock
        // The edit mark is not touched here: it goes on the account's word only ([confirm], applyDefinition).
        val settled = stored.copy(rowFresh = false, leftRow = null, leftRemoved = false)
        if (settled != stored) preferences.putObject(serviceKey(profile()), settled)
    }

    /** The server accepted [confirmed] as pushed (with or without a revision): the edit it holds is no longer unconfirmed, a later edit is. */
    internal suspend fun confirm(confirmed: Definition) = writes.withLock {
        val stored = preferences.getObject<Service>(serviceKey(profile())) ?: return@withLock
        if (hasLeft(stored) || !stored.unconfirmed || !confirmsEdit(definitionOf(stored)?.synced(), confirmed.synced())) return@withLock
        preferences.putObject(serviceKey(profile()), stored.copy(rowFresh = false, unconfirmed = false))
    }

    private fun Definition.synced(): List<Any> = listOf(model.trim(), hasKey)

    /**
     * Takes a pulled row [rowId] (null definition: removed on another phone). The row this phone holds (its own id) changes the model and
     * the key flag, never the address or the key; a row removed or moved to another address is left ([Service.leftRow]): this service stays
     * as it is, key included, and stops syncing until a new address is typed. A row this phone does not hold attaches once to a new service
     * typed here for the same address (it takes the row's id and settings and keeps its address and key), otherwise it waits and changes
     * nothing. A key this phone lacks is flagged, not guessed.
     * [stillHeld] gets this phone's definition for that row as it is at the write; false from it: saved here since the caller looked,
     * so nothing is written and the answer is false (a service and key typed in that moment are never replaced by the pulled row).
     */
    internal suspend fun applyDefinition(rowId: String, definition: Definition?, stillHeld: (Definition?) -> Boolean = { true }): Boolean = writes.withLock {
        val local = preferences.getObject<Service>(serviceKey(profile()))
        val ownFp = fingerprintOf(local)
        val mine = local != null && ownFp != null && idOf(local, ownFp) == rowId
        if (!stillHeld(if (mine) definitionOf(local) else null)) return@withLock false
        if (local == null || ownFp == null) return@withLock true
        // A setup that left its row joins a live row for its own address, whether it is the same row made again or another phone's new one (QA-BUG-3457).
        val rowFp = definition?.fp ?: rowId
        val joining = hasLeft(local)
        // A setup that saved its address again after the row was removed made a row of its own; a live row of the same address from another phone replaces it, and its own row is then removed (QA-BUG-3457, finding 2).
        // A pushed setup moves to another live row of its address with a smaller id; both phones then end on one row (QA-BUG-3500).
        val replacing = !joining && !mine && definition != null && rowFp == ownFp && !local.rowFresh && DetachedSetup.yieldsTo(idOf(local, ownFp), rowId)
        if (joining && (definition == null || !DetachedSetup.joins(true, rowFp, ownFp))) return@withLock true
        // The row this setup is in was removed, or moved to another address, on another phone: the setup stays whole and leaves the row (QA-BUG-3402).
        if (!joining && mine && (definition == null || rowFp != ownFp)) {
            preferences.putObject(serviceKey(profile()), local.copy(leftRow = rowId, leftRemoved = definition == null))
            return@withLock true
        }
        if (definition == null) return@withLock true
        var next = when {
            joining || replacing -> local.copy(rowId = rowId, rowFresh = false, leftRow = null, leftRemoved = false, movedTo = null)
            mine -> local.copy(movedTo = null)
            local.rowFresh && salt()?.let { SourceDefinition.movedFp(local.movedTo, it) } == null && rowFp == ownFp -> local.copy(rowId = rowId, rowFresh = false, leftRow = null, leftRemoved = false)
            else -> return@withLock true
        }
        // An edit the account has not confirmed stays: on a move to another row the next push sends it there, and a pulled row of this setup's own that differs is not taken over it.
        val kept = local.unconfirmed && !(mine && confirmsEdit(definitionOf(local)?.synced(), definition.synced()))
        next = next.copy(model = if (kept) next.model else definition.model, keyNeeded = definition.hasKey && next.key.isEmpty(), unconfirmed = kept)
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
