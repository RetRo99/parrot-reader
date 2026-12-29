package com.retro99.reader.data.ask

import com.retro99.server.api.SourceDefinition
import com.retro99.server.api.SyncedDefinitions
import com.retro99.server.api.SyncedDefinitionSnapshot
import com.retro99.server.api.SyncedText
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Single

/**
 * The Ask-this-book service in Parrot Cloud as the row `ask:service:<row id>`: the model, whether a key was set and `fp`, the fingerprint
 * of the address; never the address and never the key. The row id is made once and never changes, so a move to another address is an edit of
 * the same row. A phone that pulls a row keeps it waiting; the row's settings are taken when the same address is typed in here by hand
 * (the new service attaches to the row once), and the key is asked for again ("Your key could not be read: enter it again.").
 */
@Single(binds = [SyncedDefinitions::class])
class AskDefinitions(private val store: AskSettingsStore) : SyncedDefinitions {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override fun owns(name: String) = name.startsWith(PREFIX) && name.length > PREFIX.length

    /** A row for an address not typed here waits; it is never answered with a removal. */
    override val waitsForBook get() = true

    // The older fixed row `ask:service` held the address in the clear: nobody owns it, and Parrot Cloud's migration deletes it (QA-BUG-3401).

    override suspend fun current(): Map<String, String> {
        val id = store.rowId() ?: return emptyMap()
        val definition = store.definition() ?: return emptyMap()
        return mapOf(PREFIX + id to json.encodeToString(AskSettingsStore.Definition.serializer(), definition))
    }

    /** The row this setup left (removed or moved on another phone) is neither pushed nor answered with a removal, and not taken again. */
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

    override fun accepts(name: String, value: String): Boolean {
        val def = decode(value) ?: return false
        return owns(name) && SourceDefinition.isFingerprint(name.removePrefix(PREFIX)) && SyncedText.fits(def.model, 200) &&
            (def.fp == null || SourceDefinition.isFingerprint(def.fp))
    }

    override suspend fun holds(name: String) = owns(name) && store.rowId() == name.removePrefix(PREFIX)

    override suspend fun apply(name: String, value: String?) {
        store.applyDefinition(name.removePrefix(PREFIX), value?.let(::decode))
    }

    override suspend fun applyIfHeld(name: String, value: String?, held: String?): Boolean =
        store.applyDefinition(name.removePrefix(PREFIX), value?.let(::decode)) { it == held?.let(::decode) }

    private fun decode(value: String) = runCatching { json.decodeFromString(AskSettingsStore.Definition.serializer(), value) }.getOrNull()

    private companion object {
        const val PREFIX = "ask:service:"
    }
}
