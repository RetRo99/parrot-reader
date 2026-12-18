package com.retro99.cloudaccount.data

import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.cloudaccount.domain.CloudTermsAcceptanceRepository
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [CloudTermsAcceptanceRepository::class])
class SupabaseCloudTermsAcceptanceRepository(
    @Provided private val clientProvider: SupabaseClientProvider,
) : CloudTermsAcceptanceRepository {
    override suspend fun record(termsVersion: String, deviceAcceptedAt: String) {
        clientProvider.client.postgrest.rpc(
            "record_cloud_terms_acceptance",
            buildJsonObject {
                put("p_terms_version", termsVersion)
                put("p_device_accepted_at", deviceAcceptedAt)
            },
        )
    }
}
