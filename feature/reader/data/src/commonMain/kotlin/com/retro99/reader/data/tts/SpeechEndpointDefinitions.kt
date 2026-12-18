package com.retro99.reader.data.tts

import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.server.api.SyncedDefinitions
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Single

/**
 * The speech server's address, model and voice in Parrot Cloud as the row `tts:endpoint`, in the shape of sync-sources' `AskDefinitions`.
 * The key is a secret and never goes: a phone that gets the row asks for the key again, and for the notice that the book text is sent.
 * Two phones changing the row: the later write wins, like every definition row.
 */
@Single(binds = [SyncedDefinitions::class])
class SpeechEndpointDefinitions(private val store: SpeechEndpointStore) : SyncedDefinitions {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override fun owns(name: String) = name == NAME

    override suspend fun current(): Map<String, String> =
        store.definition()?.let { mapOf(NAME to json.encodeToString(SpeechEndpointStore.Definition.serializer(), it)) }.orEmpty()

    /** A row is taken only when it is a usable server whose address holds no secret (a query or fragment could carry a key). */
    override fun accepts(name: String, value: String): Boolean {
        if (name != NAME) return false
        val def = decode(value) ?: return false
        val fits = def.baseUrl.length <= 2048 && def.model.length <= 200 && def.voice.length <= 200 &&
            listOf(def.baseUrl, def.model, def.voice).none { text -> text.any { it.isISOControl() } }
        return fits && '?' !in def.baseUrl && '#' !in def.baseUrl &&
            SpeechEndpointConfig(def.baseUrl, def.model, def.voice).problem() == null
    }

    override suspend fun holds(name: String) = store.definition() != null

    override suspend fun apply(name: String, value: String?) {
        store.applyDefinition(value?.let(::decode))
    }

    override suspend fun applyIfHeld(name: String, value: String?, held: String?): Boolean =
        store.applyDefinition(value?.let(::decode)) { it == held?.let(::decode) }

    private fun decode(value: String) = runCatching { json.decodeFromString(SpeechEndpointStore.Definition.serializer(), value) }.getOrNull()

    private companion object {
        const val NAME = "tts:endpoint"
    }
}
