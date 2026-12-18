package com.retro99.cloudaccount.data

import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.domain.CloudBookStorageState
import com.retro99.cloudaccount.domain.model.CloudAuthState
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Reads `app_settings.cloud_book_storage_enabled` (20261112000000) after every sign-in or
 * sign-out; the app also calls [refresh] when it comes to the front.
 */
@Single(binds = [CloudBookStorage::class])
internal class SupabaseCloudBookStorage(
    @Provided private val clientProvider: SupabaseClientProvider,
    @Provided private val accountRepository: CloudAccountRepository,
) : CloudBookStorage {
    private val state = CloudBookStorageState(
        readFlag = {
            clientProvider.client.from("app_settings")
                .select { filter { eq("key", FLAG_KEY) } }
                .decodeList<AppSettingRow>()
                .firstOrNull()
                ?.let { row -> (row.value as? JsonPrimitive)?.booleanOrNull }
        },
        isSignedIn = { accountRepository.currentAuthState() is CloudAuthState.SignedIn },
    )

    override val enabled: StateFlow<Boolean> get() = state.enabled

    override suspend fun refresh() = state.refresh()

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            accountRepository.observeAuthState().distinctUntilChanged().collect { refresh() }
        }
    }

    private companion object {
        const val FLAG_KEY = "cloud_book_storage_enabled"
    }
}

@Serializable
private data class AppSettingRow(val value: JsonElement)
