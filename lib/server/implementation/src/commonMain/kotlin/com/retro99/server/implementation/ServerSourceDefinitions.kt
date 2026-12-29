package com.retro99.server.implementation

import co.touchlab.kermit.Logger
import com.retro99.base.server.ServerAddress
import com.retro99.base.server.isCatalogue
import com.retro99.server.api.DuplicateServerException
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.SourceDefinition
import com.retro99.server.api.SourceExtras
import com.retro99.server.api.SyncedText
import com.retro99.server.api.SyncedDefinitions
import com.retro99.server.api.SyncedDefinitionSnapshot
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The servers, libraries and catalogue sources of the active profile as Parrot Cloud rows `src:<type>:<row id>` (audit items 17, 24, 25).
 * A row holds the settings (type, enabled, list entries are books, instance ids, extras, display name, an OPDS account's user name as a
 * pre-fill) and never the address: it carries `fp`, a fingerprint of the address ([SourceDefinition.fingerprintOf], salted per account), so
 * no server address leaves the phone (server-fingerprint-sync). The row id is made once when a setup is created and never changes, so a
 * move to another address is an ordinary edit of the same row; a setup that predates ids is named by the fingerprint of its address, and
 * that name is its id for good. Dropbox is named by its account and has a fixed public address.
 * A new phone does not get a server from a row. A pulled row waits; when the user adds the same address by hand, its fingerprint matches
 * the new setup, which attaches to the row once (stores the row id) and keeps its own address and key. A removal removes the setup that
 * holds the row's id and nothing else. A legacy row that still holds an address is read as a waiting row (its address ignored).
 * The display name travels only if it holds no part of the address ([SourceDefinition.revealsAddress]); a blank or revealing pulled name
 * leaves this phone's name. Passwords and tokens are never in a row. Parrot Cloud and Local are managed entries, not definitions.
 * A source whose address has a token-like path segment or an `@` that is not user info is left out of the sync (a secret in a URL that cannot
 * be cut), and so is one whose name holds an `@`. A local address is per network and never synced. Only `scheme://host[:port]/path` is
 * fingerprinted ([ServerAddress.syncable]): the query and fragment are cut.
 */
@Single(binds = [SyncedDefinitions::class])
class ServerSourceDefinitions(
    @Provided private val registry: ServerRegistry,
    @Provided private val extras: List<SourceExtras>,
) : SyncedDefinitions {
    private val log = Logger.withTag("ServerSourceDefinitions")

    override fun owns(name: String) = name.startsWith(SourceDefinition.PREFIX)

    /** A row without an address; a legacy row that has one is read the same way, its address ignored (except Dropbox's fixed one). */
    override fun accepts(name: String, value: String): Boolean {
        val def = SourceDefinition.decode(value) ?: return false
        val type = ServerType.fromIdentifier(def.type) ?: return false
        return type !in MANAGED && def.withinBounds() && '@' !in def.name && rowNameFits(type, def, name)
    }

    /** Dropbox: its fixed address and a fingerprint name (the salt is not needed to check the shape). Any other type: the row is named for its own type, by an id. */
    private fun rowNameFits(type: ServerType, def: SourceDefinition, name: String): Boolean {
        val prefix = "${SourceDefinition.PREFIX}${type.identifier}:"
        return name.startsWith(prefix) && SourceDefinition.isFingerprint(name.removePrefix(prefix)) &&
            (type != ServerType.Dropbox || def.url == SourceDefinition.DROPBOX_URL)
    }

    override val waitsForBook: Boolean get() = true

    override suspend fun current(): Map<String, String> = snapshot(registry.getAllServers()).values

    override suspend fun snapshot(): SyncedDefinitionSnapshot = snapshot(registry.getAllServers())

    override suspend fun pushAccepted(names: Set<String>, values: Map<String, String>) {
        val salt = registry.addressSalt() ?: return
        for (server in registry.getAllServers()) if (server.rowFresh && server.syncRowName(salt) in names) {
            registry.updateServerIf(server, server.copy(rowFresh = false)) { true }
        }
    }

    /** Without the account's salt no row can be named: nothing is held, nothing is withheld, and so nothing looks removed. */
    private suspend fun snapshot(servers: List<ServerConfig>): SyncedDefinitionSnapshot {
        val salt = registry.addressSalt() ?: return SyncedDefinitionSnapshot(emptyMap(), emptySet())
        val sources = mutableMapOf<String, MutableList<Pair<ServerConfig, String>>>()
        for (server in servers.filter { it.type !in MANAGED }) {
            val address = server.syncUrl
            if (address == null || !SourceDefinition.isWebAddress(address)) {
                log.i { "${server.type.identifier} source left out of the sync: its address or name holds a secret that cannot be cut out, or the address is empty or not http(s)" }
                continue
            }
            val name = server.syncRowName(salt) ?: continue
            sources.getOrPut(name) { mutableListOf() }.add(server to address)
        }
        // A query stays on this phone. When that makes two catalogues share a row, neither
        // represents the row safely, and withholding it must not look like a removal.
        val withheld = sources.filterValues { it.size > 1 }.keys + servers.mapNotNull { it.olderRowName(salt) }
        val values = buildMap {
            for ((name, candidates) in sources) {
                val (server, address) = candidates.singleOrNull() ?: continue
                put(
                    name,
                    SourceDefinition(
                        type = server.type.identifier,
                        name = server.name.takeUnless { server.type != ServerType.Dropbox && SourceDefinition.revealsAddress(it, address) } ?: "",
                        url = if (server.type == ServerType.Dropbox) SourceDefinition.canonicalUrl(address) else "",
                        enabled = server.enabled,
                        listEntriesAreBooks = server.listEntriesAreBooks,
                        instanceIds = server.instanceIds,
                        extras = extras.firstOrNull { it.type == server.type }?.read(server),
                        accountName = server.takeIf { it.type == ServerType.Opds }?.accountName?.let(SourceDefinition::syncableAccountName),
                        accountNameRemoved = server.type == ServerType.Opds && server.accountName == null && server.accountNameRemoved,
                        fp = if (server.type == ServerType.Dropbox) null else SourceDefinition.movedFp(server.movedTo, salt) ?: SourceDefinition.fingerprintOf(address, salt),
                    ).encode(),
                )
            }
        }
        return SyncedDefinitionSnapshot(values, withheld)
    }

    /** One read of the server list and no extras: a pull calls this per applied row. Same answer as [current] (a name two servers share is withheld, so not held). */
    override suspend fun holds(name: String): Boolean {
        val salt = registry.addressSalt() ?: return false
        return registry.getAllServers().count { it.syncRowName(salt) == name } == 1
    }

    override suspend fun withheldNamesForPush(): Set<String> {
        val salt = registry.addressSalt() ?: return emptySet()
        val servers = registry.getAllServers()
        return servers.mapNotNull { it.syncRowName(salt) }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys + servers.mapNotNull { it.olderRowName(salt) }
    }

    override suspend fun apply(name: String, value: String?) {
        applyRow(name, value, registry.getAllServers())
    }

    override suspend fun applyIfHeld(name: String, value: String?, held: String?): Boolean {
        // The portable comparison and registry compare-and-set share this physical snapshot.
        val servers = registry.getAllServers()
        val verified = snapshot(servers).values
        val now = verified[name]
        // Changed here since the sync read, and not already the pulled value: this phone's edit stays.
        if (now != held && now != value) return false
        return applyRow(name, value, servers, verified)
    }

    private suspend fun applyRow(
        name: String,
        value: String?,
        servers: List<ServerConfig>,
        verified: Map<String, String>? = null,
    ): Boolean {
        // No salt yet: the row cannot be matched to a server, so it is not answered and stays noted.
        val salt = registry.addressSalt() ?: return false
        // A server whose address or name is secret-shaped is local only: no pull edits or removes it.
        val matches = servers.filter { it.syncRowName(salt) == name }
        if (matches.size > 1) return true
        if (value == null) {
            val gone = matches.singleOrNull() ?: return true
            return registry.removeServerIf(gone) { current -> current.hasNoOtherSource(name, gone.id, salt) }
        }
        val def = SourceDefinition.decode(value) ?: return true
        val type = ServerType.fromIdentifier(def.type)?.takeIf { it !in MANAGED } ?: return true
        if ('@' in def.name || !rowNameFits(type, def, name)) return true
        // A row never adds a server except Dropbox (its address is fixed). Another row waits, or attaches once to a new setup of the same address.
        val existing = matches.singleOrNull() ?: if (type == ServerType.Dropbox) {
            if (servers.any { sameServer(it, def) }) return true
            null
        } else attachable(servers, type, def.fp ?: name.substringAfterLast(':'), salt) ?: return true
        val sourceExtras = extras.firstOrNull { it.type == type }
        val server = if (existing != null) {
            val rowFp = def.fp ?: name.substringAfterLast(':')
            val ownFp = existing.syncUrl?.let { SourceDefinition.fingerprintOf(it, salt) }
            val next = existing.copy(
                name = pulledName(existing, def),
                enabled = def.enabled,
                listEntriesAreBooks = def.listEntriesAreBooks,
                instanceIds = mergedInstanceIds(type, existing.instanceIds, def.instanceIds),
            ).let { if (!type.isCatalogue) it else it.copy(accountName = pulledAccountName(existing, def, type), accountNameRemoved = pulledRemoved(existing, def)) }
                .let {
                    when {
                        type == ServerType.Dropbox -> it
                        matches.isEmpty() -> it.copy(rowId = name.substringAfterLast(':'), rowFresh = false, movedTo = null)
                        else -> it.copy(movedTo = rowFp.takeIf { fp -> fp != ownFp }?.let { fp -> SourceDefinition.markMoved(fp, salt) })
                    }
                }
            val saveServer = suspend {
                if (next == existing) registry.getServer(existing.id) == existing
                else registry.updateServerIf(existing, next) { current -> current.hasNoOtherSource(name, existing.id, salt) }
            }
            if (sourceExtras != null && verified != null) {
                val local = verified[existing.syncRowName(salt)]?.let(SourceDefinition::decode) ?: return false
                return sourceExtras.adoptedIfHeld(
                    next, def.extras, registry.isAuthenticated(existing.id), local.extras, saveServer,
                )
            }
            if (next != existing && !saveServer()) return false
            next
        } else {
            try {
                registry.addServerIf(def, type) { current ->
                    current.none { it.syncRowName(salt) == name || sameServer(it, def) }
                } ?: return false
            } catch (duplicate: DuplicateServerException) {
                // The same server was added here after the sync read, so that one stays.
                return false
            }
        }
        sourceExtras?.adopted(server, def.extras, signedIn = registry.isAuthenticated(server.id))
        return true
    }

    /** Only Dropbox is added from a row, and only the same account (by instance id) is the same source. */
    private fun sameServer(local: ServerConfig, def: SourceDefinition): Boolean =
        local.type == ServerType.Dropbox && def.type == ServerType.Dropbox.identifier && local.instanceIds.any { it in def.instanceIds }

    /** A blank name, or one that holds a part of this phone's address for the server, leaves this phone's name. */
    private fun pulledName(existing: ServerConfig, def: SourceDefinition): String =
        def.name.takeUnless { it.isBlank() || existing.type != ServerType.Dropbox && SourceDefinition.revealsAddress(it, existing.baseUrl) } ?: existing.name

    /**
     * Both phones' ids, in one order whatever the order they met in, so two phones that hold different lists for one address end on the same
     * row (QA-BUG-0622). Dropbox's first id is the account's name and stays first; elsewhere the order means nothing.
     * shortcut: capped at the 8 a row may hold, so a ninth id is dropped (the same on every phone).
     */
    private fun mergedInstanceIds(type: ServerType, own: List<String>, pulled: List<String>): List<String> {
        val all = (own + pulled).distinct()
        val head = (own.firstOrNull() ?: pulled.firstOrNull())?.takeIf { type == ServerType.Dropbox }
        return (listOfNotNull(head) + all.filter { it != head }.sorted()).take(8)
    }

    /** The one new setup (never pushed, never attached) of [type] whose address has the fingerprint [fp]: it takes the pulled row for its own, once. */
    private fun attachable(servers: List<ServerConfig>, type: ServerType, fp: String, salt: ByteArray): ServerConfig? =
        servers.filter { it.type == type && it.rowFresh && SourceDefinition.movedFp(it.movedTo, salt) == null && it.syncUrl?.let { url -> SourceDefinition.fingerprintOf(url, salt) } == fp }
            .singleOrNull()

    private fun Collection<ServerConfig>.hasNoOtherSource(rowName: String, id: String, salt: ByteArray): Boolean =
        none { it.id != id && it.syncRowName(salt) == rowName }

    private val ServerConfig.syncUrl: String? get() = ServerAddress.syncable(baseUrl)?.takeUnless { '@' in name }

    /**
     * The row a build before QA-BUG-0652 put on the account for a server whose address names the sign-in account: no longer a row here, but an older phone
     * may hold it. Withheld, never removed or rewritten: a removal would delete the server on the phones that still read it.
     */
    private fun ServerConfig.olderRowName(salt: ByteArray): String? =
        if (syncUrl != null || '@' in name || type in MANAGED) null
        else ServerAddress.syncable(baseUrl, allowAccountPath = true)?.takeIf { SourceDefinition.isWebAddress(it) }?.let { SourceDefinition.nameOf(type, it, instanceIds, salt) }

    /** The row this setup is: its own id (the fingerprint of its address while it has none; Dropbox: its account). */
    private fun ServerConfig.syncRowName(salt: ByteArray): String? =
        syncUrl?.takeIf { type !in MANAGED && SourceDefinition.isWebAddress(it) }?.let {
            if (rowId != null && type != ServerType.Dropbox) SourceDefinition.rowName(type, rowId!!) else SourceDefinition.nameOf(type, legacyAddress ?: it, instanceIds, salt)
        }

    /** A row with a name sets the hint; one without leaves this phone's (an older build never sends the field); an explicit removal clears it. Never a token-shaped name. */
    private fun pulledAccountName(existing: ServerConfig, def: SourceDefinition, type: ServerType): String? = when {
        type != ServerType.Opds -> null
        SourceDefinition.syncableAccountName(def.accountName) != null -> SourceDefinition.syncableAccountName(def.accountName)
        def.accountNameRemoved -> null
        else -> existing.accountName
    }

    /** A pulled name ends this phone's own removal (the name is newer news); a pulled removal is not this phone's, so it is never sent back. */
    private fun pulledRemoved(existing: ServerConfig, def: SourceDefinition) =
        existing.accountNameRemoved && SourceDefinition.syncableAccountName(def.accountName) == null

    private companion object {
        val MANAGED = setOf(ServerType.ParrotCloud, ServerType.Local)
    }
}
