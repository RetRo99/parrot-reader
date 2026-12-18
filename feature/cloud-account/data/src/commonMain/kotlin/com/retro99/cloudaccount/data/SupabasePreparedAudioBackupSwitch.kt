package com.retro99.cloudaccount.data

import com.retro99.books.domain.PreparedAudioBackupSwitch
import com.retro99.cloud.implementation.SupabaseClientProvider
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** `set_prepared_audio_backup_off` (20261106000000); it raises for a book the caller does not own. */
@Single(binds = [PreparedAudioBackupSwitch::class])
internal class SupabasePreparedAudioBackupSwitch(
    @Provided private val clientProvider: SupabaseClientProvider,
) : PreparedAudioBackupSwitch {
    override suspend fun setBackupOff(cloudBookId: String, off: Boolean): Boolean =
        clientProvider.client.setPreparedAudioBackupOff(cloudBookId, off)
}

/** Whether the book's backup was off before this call. */
internal suspend fun SupabaseClient.setPreparedAudioBackupOff(cloudBookId: String, off: Boolean): Boolean =
    postgrest.rpc(
        "set_prepared_audio_backup_off",
        buildJsonObject {
            put("p_cloud_book_id", cloudBookId)
            put("p_off", off)
        },
    ).decodeAs<JsonObject>()["was_off"]?.jsonPrimitive?.booleanOrNull
        // No answer to read: assume a hold, so held chapters are still sent again.
        ?: true
