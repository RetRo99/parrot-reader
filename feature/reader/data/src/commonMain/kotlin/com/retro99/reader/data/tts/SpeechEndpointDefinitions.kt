package com.retro99.reader.data.tts

import com.retro99.server.api.SourceDefinition
import com.retro99.server.api.SyncedDefinitions
import com.retro99.server.api.SyncedDefinitionSnapshot
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Single

/**
 * The speech server in Parrot Cloud as the row `tts:endpoint:<row id>`, in the shape of [com.retro99.reader.data.ask.AskDefinitions]:
 * the model, voice, kind and `fp` (the fingerprint of the address), never the address and never the key. A phone that pulls a row keeps it
 * waiting; its settings are taken when the same address is typed in here by hand. Two phones changing the row: the later write wins, like every definition row.
 */
@Single(binds = [SyncedDefinitions::class])
class SpeechEndpointDefinitions(private val store: SpeechEndpointStore) : SyncedDefinitions {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override fun owns(name: String) = name.startsWith(PREFIX) && name.length > PREFIX.length

    /** A row for an address not typed here waits; it is never answered with a removal. */
    override val waitsForBook get() = true

    override suspend fun current(): Map<String, String> {
        val id = store.rowId() ?: return emptyMap()
        val definition = store.definition() ?: return emptyMap()
        return mapOf(PREFIX + id to json.encodeToString(SpeechEndpointStore.Definition.serializer(), definition))
    }

    /** The row this server left (removed or moved on another phone) is neither pushed nor answered with a removal, and not taken again. */
    override suspend fun snapshot(): SyncedDefinitionSnapshot = SyncedDefinitionSnapshot(current(), withheldNamesForPush())

    override suspend fun withheldNamesForPush(): Set<String> = setOfNotNull(store.leftRow()?.let { PREFIX + it })

    override suspend fun pushAccepted(names: Set<String>, values: Map<String, String>) {
        val own = store.rowId()?.let { PREFIX + it } ?: return
        if (own in names) store.markPushed()
    }

    override suspend fun pushConfirmed(values: Map<String, String>) {
        val own = store.rowId()?.let { PREFIX + it } ?: return
        values[own]?.let(::decode)?.let { store.confirm(it) }
    }

    /** A row is taken only when it names a model and a voice that fit and hold no control character. */
    override fun accepts(name: String, value: String): Boolean {
        if (!owns(name)) return false
        val def = decode(value) ?: return false
        return SourceDefinition.isFingerprint(name.removePrefix(PREFIX)) && (def.fp == null || SourceDefinition.isFingerprint(def.fp)) && def.model.isNotBlank() && def.model.length <= 200 && def.voice.length <= 200 &&
            listOf(def.model, def.voice, def.kind).none { text -> text.any { it.isISOControl() } }
    }

    override suspend fun holds(name: String) = owns(name) && store.rowId() == name.removePrefix(PREFIX)

    override suspend fun apply(name: String, value: String?) {
        store.applyDefinition(name.removePrefix(PREFIX), value?.let(::decode))
    }

    override suspend fun applyIfHeld(name: String, value: String?, held: String?): Boolean =
        store.applyDefinition(name.removePrefix(PREFIX), value?.let(::decode)) { it == held?.let(::decode) }

    private fun decode(value: String) = runCatching { json.decodeFromString(SpeechEndpointStore.Definition.serializer(), value) }.getOrNull()

    private companion object {
        const val PREFIX = "tts:endpoint:"
    }
}
