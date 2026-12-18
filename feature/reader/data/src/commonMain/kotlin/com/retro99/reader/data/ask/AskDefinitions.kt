package com.retro99.reader.data.ask

import com.retro99.server.api.SyncedDefinitions
import com.retro99.server.api.SyncedText
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Single

/**
 * The Ask-this-book service's address and model in Parrot Cloud as the row `ask:service` (audit item 22). The key is a secret and
 * never goes: a phone that gets the row asks for the key again ("Your key could not be read: enter it again.").
 */
@Single(binds = [SyncedDefinitions::class])
class AskDefinitions(private val store: AskSettingsStore) : SyncedDefinitions {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override fun owns(name: String) = name == NAME

    override suspend fun current(): Map<String, String> =
        store.definition()?.let { mapOf(NAME to json.encodeToString(AskSettingsStore.Definition.serializer(), it)) }.orEmpty()

    override fun accepts(name: String, value: String): Boolean {
        val def = decode(value) ?: return false
        return name == NAME && (def.baseUrl.startsWith("http://") || def.baseUrl.startsWith("https://")) && !addressHoldsSecret(def.baseUrl) &&
            SyncedText.fits(def.baseUrl, 2048) && SyncedText.fits(def.model, 200)
    }

    override suspend fun holds(name: String) = store.definition() != null

    override suspend fun apply(name: String, value: String?) {
        store.applyDefinition(value?.let(::decode))
    }

    override suspend fun applyIfHeld(name: String, value: String?, held: String?): Boolean =
        store.applyDefinition(value?.let(::decode)) { it == held?.let(::decode) }

    private fun decode(value: String) = runCatching { json.decodeFromString(AskSettingsStore.Definition.serializer(), value) }.getOrNull()

    private companion object {
        const val NAME = "ask:service"
    }
}
