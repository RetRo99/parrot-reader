package com.retro99.server.api

import com.retro99.base.server.ServerType
import kotlinx.serialization.Serializable

/**
 * Configuration for a registered server instance.
 */
@Serializable
data class ServerConfig(
    val id: String,                    // Unique identifier (UUID)
    val name: String,                  // User-defined display name
    @Serializable(with = ServerTypeSerializer::class)
    val type: ServerType,              // Type of server
    val baseUrl: String,               // Base URL (e.g., "https://books.example.com")
    val addedAt: Long,                 // Timestamp when server was added
    val lastConnectedAt: Long? = null, // Last successful connection
    val enabled: Boolean = true,
    /** Preset-supplied presentation hint. Never inferred from the address or provider name. */
    val listEntriesAreBooks: Boolean = false,
    /** Preset-supplied search address, used instead of the one the catalogue advertises. */
    val searchTemplate: String? = null,
    /** Ids the server returned at sign-in that are unique to its installation (Audiobookshelf). */
    val instanceIds: List<String> = emptyList(),
    /** Custom HTTP headers sent with every request to this server (see [ServerAccess]). Secret values. */
    val headers: List<ServerHeader> = emptyList(),
    /** A second address (a LAN one) tried first while it answers; null for none. */
    val localAddress: String? = null,
    /** A catalogue's account user name (never the password), kept so it syncs and fills in the sign-in form on a new phone. */
    val accountName: String? = null,
    /** True after the user removed the account or its name on this phone, until a name is set again: only then does the synced row tell other phones to clear their hint. */
    val accountNameRemoved: Boolean = false,
    /**
     * The id of this setup's synced row (kept on this phone only, never synced as a field). Null: a setup that never got one, whose row is
     * named by the fingerprint of its address (how rows on accounts were named before ids), until it is edited.
     */
    val rowId: String? = null,
    /** A new setup whose row id is its own and was never pushed or attached to a row: the one kind of setup a pulled row of the same address may attach to. */
    val rowFresh: Boolean = false,
    /** The fingerprint (tagged with the salt it was made under, see [SourceDefinition.markMoved]) the account's row holds when it is not this address's (the row moved here from another address): this phone waits for the address to be added. */
    val movedTo: String? = null,
    /**
     * The address this setup had when it was edited while it had no row id and the account had no salt yet (this phone only, never synced): the id
     * it gets at the first read with a salt is the fingerprint of this address, the name its row has on the account.
     */
    val legacyAddress: String? = null,
)
