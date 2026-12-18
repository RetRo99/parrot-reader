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
 * The servers, libraries and catalogue sources of the active profile as Parrot Cloud rows `src:<type>:<hash of the address>`
 * (audit items 17, 24, 25). Only an OPDS catalogue's account user name travels, as a pre-fill (two phones may sign in as different people, so it never edits account details). One server is one name on every phone, so a source added on two phones is one row and a removal
 * on one phone is a removal on both. A pulled definition is added signed out: its secrets are never in the row, so the
 * server card offers "Sign in again" and nothing connects with an empty password. Parrot Cloud and Local are managed
 * entries, not definitions. A source whose address has a token-like path segment or an `@` that is not user info is left out
 * of the sync (a secret in a URL that cannot be cut), and so is one whose name holds an `@` (a sign-in name or an address with one, typed as
 * the name). A local address is per network and never synced, pulled or pushed. The address in a row is its one canonical spelling
 * ([SourceDefinition.canonicalUrl]), so two phones that typed one server differently send the same value.
 * Only `scheme://host[:port]/path` travels ([ServerAddress.syncable]): the query and fragment are cut, and a source whose address has an `@`, an odd authority or a
 * token-shaped path segment stays on the phone. A catalogue's search address never travels (the new phone reads the catalogue's own search link from its feed, and a
 * row that carries one is added without it); its account's user name (never the password) does.
 */
@Single(binds = [SyncedDefinitions::class])
class ServerSourceDefinitions(
    @Provided private val registry: ServerRegistry,
    @Provided private val extras: List<SourceExtras>,
) : SyncedDefinitions {
    private val log = Logger.withTag("ServerSourceDefinitions")

    override fun owns(name: String) = name.startsWith(SourceDefinition.PREFIX)

    override fun accepts(name: String, value: String): Boolean {
        val def = SourceDefinition.decode(value) ?: return false
        val type = ServerType.fromIdentifier(def.type) ?: return false
        return type !in MANAGED && def.withinBounds() && SourceDefinition.isWebAddress(def.url) && (type != ServerType.Dropbox || def.url == SourceDefinition.DROPBOX_URL) && isClean(def.name, def.url) &&
            SourceDefinition.nameOf(type, def.url, def.instanceIds) == name
    }

    override suspend fun current(): Map<String, String> = snapshot().values

    override suspend fun snapshot(): SyncedDefinitionSnapshot = snapshot(registry.getAllServers())

    private suspend fun snapshot(servers: List<ServerConfig>): SyncedDefinitionSnapshot {
        val sources = mutableMapOf<String, MutableList<Pair<ServerConfig, String>>>()
        for (server in servers.filter { it.type !in MANAGED }) {
            val address = server.syncUrl
            if (address == null || !SourceDefinition.isWebAddress(address)) {
                log.i { "${server.type.identifier} source left out of the sync: its address or name holds a secret that cannot be cut out, or the address is empty or not http(s)" }
                continue
            }
            val name = SourceDefinition.nameOf(server.type, address, server.instanceIds)
            sources.getOrPut(name) { mutableListOf() }.add(server to address)
        }
        // A query stays on this phone. When that makes two catalogues share a row, neither
        // represents the row safely, and withholding it must not look like a removal.
        val withheld = sources.filterValues { it.size > 1 }.keys + servers.mapNotNull { it.olderRowName() }
        val values = buildMap {
            for ((name, candidates) in sources) {
                val (server, address) = candidates.singleOrNull() ?: continue
                put(
                    name,
                    SourceDefinition(
                        type = server.type.identifier,
                        name = server.name,
                        url = SourceDefinition.canonicalUrl(address),
                        enabled = server.enabled,
                        listEntriesAreBooks = server.listEntriesAreBooks,
                        instanceIds = server.instanceIds,
                        extras = extras.firstOrNull { it.type == server.type }?.read(server),
                        accountName = server.takeIf { it.type == ServerType.Opds }?.accountName?.let(SourceDefinition::syncableAccountName),
                        accountNameRemoved = server.type == ServerType.Opds && server.accountName == null && server.accountNameRemoved,
                    ).encode(),
                )
            }
        }
        return SyncedDefinitionSnapshot(values, withheld)
    }

    /** One read of the server list and no extras: a pull calls this per applied row. Same answer as [current] (a name two servers share is withheld, so not held). */
    override suspend fun holds(name: String): Boolean = registry.getAllServers().count { it.syncRowName() == name } == 1

    override suspend fun withheldNamesForPush(): Set<String> {
        val servers = registry.getAllServers()
        return servers.mapNotNull { it.syncRowName() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys + servers.mapNotNull { it.olderRowName() }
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
        // A server whose address or name is secret-shaped is local only: no pull edits or removes it.
        val matches = servers.filter { it.syncRowName() == name }
        if (matches.size > 1) return true
        if (value == null) {
            val gone = matches.singleOrNull() ?: return true
            return registry.removeServerIf(gone) { current -> current.hasNoOtherSource(name, gone.id) }
        }
        val def = SourceDefinition.decode(value) ?: return true
        val type = ServerType.fromIdentifier(def.type)?.takeIf { it !in MANAGED } ?: return true
        if (!SourceDefinition.isWebAddress(def.url) || !isClean(def.name, def.url)) return true
        // The name is the identity of the address in the row: a row under another server's name never edits that server.
        if (SourceDefinition.nameOf(type, def.url, def.instanceIds) != name) return true
        // A Dropbox token goes only to Dropbox's own address, never to one a pulled row names.
        if (type == ServerType.Dropbox && def.url != SourceDefinition.DROPBOX_URL) return true
        val existing = matches.singleOrNull()
            ?: servers.firstOrNull { sameServer(it, def) }
        val sourceExtras = extras.firstOrNull { it.type == type }
        val server = if (existing != null) {
            val next = existing.copy(
                name = def.name,
                enabled = def.enabled,
                listEntriesAreBooks = def.listEntriesAreBooks,
                instanceIds = mergedInstanceIds(type, existing.instanceIds, def.instanceIds),
            ).let { if (!type.isCatalogue) it else it.copy(accountName = pulledAccountName(existing, def, type), accountNameRemoved = pulledRemoved(existing, def)) }
            val saveServer = suspend {
                if (next == existing) registry.getServer(existing.id) == existing
                else registry.updateServerIf(existing, next) { current -> current.hasNoOtherSource(name, existing.id) }
            }
            if (sourceExtras != null && verified != null) {
                val local = verified[existing.syncRowName()]?.let(SourceDefinition::decode) ?: return false
                return sourceExtras.adoptedIfHeld(
                    next, def.extras, registry.isAuthenticated(existing.id), local.extras, saveServer,
                )
            }
            if (next != existing && !saveServer()) return false
            next
        } else {
            try {
                registry.addServerIf(def, type) { current ->
                    current.none { it.syncRowName() == name || sameServer(it, def) }
                } ?: return false
            } catch (duplicate: DuplicateServerException) {
                // The same server was added here after the sync read, so that one stays.
                return false
            }
        }
        sourceExtras?.adopted(server, def.extras, signedIn = registry.isAuthenticated(server.id))
        return true
    }

    /**
     * Never by instance id outside Dropbox: another address is another server (a new row), so a pull cannot edit the server that
     * holds this phone's sign-in. A pull also never writes an address or a local address of a server that exists here.
     */
    private fun sameServer(local: ServerConfig, def: SourceDefinition): Boolean =
        local.type.identifier == def.type && local.type !in MANAGED && local.syncUrl != null && when (local.type) {
            ServerType.Dropbox -> local.instanceIds.any { it in def.instanceIds }
            else -> local.syncUrl?.let { ServerAddress.sameServer(it, def.url) } == true
        }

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

    private fun Collection<ServerConfig>.hasNoOtherSource(rowName: String, id: String): Boolean =
        none { it.id != id && it.syncRowName() == rowName }

    private val ServerConfig.syncUrl: String? get() = ServerAddress.syncable(baseUrl)?.takeUnless { '@' in name }

    /**
     * The row a build before QA-BUG-0652 put on the account for a server whose address names the sign-in account: no longer a row here, but an older phone
     * may hold it. Withheld, never removed or rewritten: a removal would delete the server on the phones that still read it.
     */
    private fun ServerConfig.olderRowName(): String? =
        if (syncUrl != null || '@' in name || type in MANAGED) null
        else ServerAddress.syncable(baseUrl, allowAccountPath = true)?.takeIf { SourceDefinition.isWebAddress(it) }?.let { SourceDefinition.nameOf(type, it, instanceIds) }

    private fun ServerConfig.syncRowName(): String? =
        syncUrl?.takeIf { type !in MANAGED && SourceDefinition.isWebAddress(it) }
            ?.let { SourceDefinition.nameOf(type, it, instanceIds) }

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

        /** A name without `@` and an address that is its own synced form: user info, secret query keys and fragments never come in from a row. */
        fun isClean(name: String, url: String) =
            '@' !in name && ServerAddress.syncable(url)?.let { SourceDefinition.canonicalUrl(it) == SourceDefinition.canonicalUrl(url) } == true
    }
}
