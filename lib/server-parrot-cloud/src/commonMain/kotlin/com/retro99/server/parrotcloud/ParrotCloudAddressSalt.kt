package com.retro99.server.parrotcloud

import co.touchlab.kermit.Logger
import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.preferences.api.Preferences
import com.retro99.server.api.AddressSalt
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The account's address salt (migration 20261212150000): one random value per Parrot Cloud account that the database makes and only its
 * owner can read. It keys the address fingerprints in definition row names ([com.retro99.server.api.SourceDefinition.fingerprintOf]), so it
 * is the same on every phone of the account and never travels in a row. Fetched once after sign-in and kept per account on this phone
 * ([AddressSalt]); until it is there no definition row is named, so none is pushed.
 */
@Single
class ParrotCloudAddressSalt(
    @Provided private val clientProvider: SupabaseClientProvider,
    @Provided private val preferences: Preferences,
) {
    private val log = Logger.withTag("ParrotCloudAddressSalt")

    /** The salt of the signed-in account (kept, or fetched and kept), or null when signed out, offline or the server did not answer. */
    suspend fun ensure(): ByteArray? {
        if (!clientProvider.isConfigured) return null
        val session = clientProvider.currentSessionState()
        val account = session.accountId?.takeIf { session.status !is SessionStatus.NotAuthenticated } ?: return null
        AddressSalt.read(preferences, account)?.let { return it }
        val hex = clientProvider.client.postgrest.rpc("parrot_address_salt", buildJsonObject { }).decodeAs<String>()
        val salt = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        AddressSalt.store(preferences, account, salt)
        log.d { "address salt stored for the signed-in account" }
        return salt
    }
}
