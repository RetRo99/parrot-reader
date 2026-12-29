package com.retro99.server.parrotcloud

import co.touchlab.kermit.Logger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.retro99.server.api.SyncJson
import com.retro99.books.domain.BookFinishMarks
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingSync
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.toReaderSettingsMutation
import com.retro99.database.api.reader.ReaderSettingsMutation
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.enqueueUpsert
import com.retro99.database.api.sync.pendingIds
import com.retro99.server.parrotcloud.prefs.AppPreferenceSyncPolicy
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock

/** Per-setting-key cloud sync. Device-specific TTS voices and custom font selections stay local. */
@Single
class ParrotCloudReaderSettingsSync(
    @Provided private val readerSettingsDatabase: ReaderSettingsDatabase,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
) {
    private val json = SyncJson

    /** Backfills local settings that predate durable outbox capture, after cloud changes were pulled. */
    suspend fun enqueueUnsynced(cloudUserId: String, withheldDefinitions: Set<String> = emptySet()) {
        migrateFinishMarks(cloudUserId)
        val pendingKeys = syncOutboxDatabase.pendingIds(cloudUserId, SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS)
        readerSettingsDatabase.getAll()
            .filter { it.remoteRevision == null && it.deletedAt == null && it.isCloudSyncable() }
            .filterNot { it.key in pendingKeys || isWithheldDefinition(it.key, it.value, withheldDefinitions) }
            .forEach { setting ->
                syncOutboxDatabase.enqueueUpsert(
                    SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, setting.key, setting.value, cloudUserId,
                )
            }
    }

    /**
     * Rewrites each hand finish mark made before 2026-10-18 (key with '-' or a plain value, no
     * uuid in the value) to the [BookFinishMarks.key] form with a JSON value that carries the
     * uuid, queued like a new mark; the old row is deleted. A book with several rows keeps the
     * later mark. Rows already in that form are left alone, so a second run does nothing.
     */
    private suspend fun migrateFinishMarks(cloudUserId: String) {
        val rows = readerSettingsDatabase.getAll().filter { it.deletedAt == null }
        val marks = rows.mapNotNull { row -> BookFinishMarks.decode(row.key, row.value)?.let { (uuid, mark) -> Triple(row, uuid, mark) } }
        val mutations = mutableListOf<ReaderSettingsMutation>()
        val oldRows = mutableListOf<ReaderSettingsEntity>()
        marks.groupBy { (_, uuid, _) -> BookFinishMarks.key(uuid) }.forEach { (key, group) ->
            val best = group.maxByOrNull { it.third.atMillis }!!
            val value = BookFinishMarks.encode(best.second, best.third)
            val current = group.firstOrNull { it.first.key == key }?.first
            oldRows += group.map { it.first }.filter { it.key != key }
            if (current?.value == value) return@forEach
            mutations += ReaderSettingsEntity(key, value, current?.remoteRevision, deletedAt = null)
                .toReaderSettingsMutation(cloudUserId)
        }
        if (mutations.isNotEmpty()) readerSettingsDatabase.upsertSettingsWithMutations(mutations)
        if (oldRows.isNotEmpty()) readerSettingsDatabase.upsertSettings(oldRows.map { it.copy(deletedAt = Clock.System.now().toString()) })
    }

    /** A queued local value must not block the first pull once it has no unique owner. */
    suspend fun discardWithheldDefinitions(cloudUserId: String, withheldDefinitions: Set<String>) {
        if (withheldDefinitions.isEmpty()) return
        val pending = syncOutboxDatabase.getPendingIncludingUnassigned(cloudUserId)
        discardWithheld(pending, withheldDefinitions)
    }

    /** Drops device-only settings and rechecks source ownership immediately before sending a batch. */
    suspend fun preparePush(entries: List<SyncOutboxEntry>, withheldDefinitions: Set<String> = emptySet()): List<SyncOutboxEntry> {
        val discarded = discardWithheld(entries, withheldDefinitions)
        val (deviceOnly, portable) = entries.filterNot { it.mutationId in discarded }.partition { entry ->
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS && !entry.isCloudSyncable()
        }
        deviceOnly.forEach { syncOutboxDatabase.delete(it.mutationId) }
        return portable
    }

    private suspend fun discardWithheld(entries: List<SyncOutboxEntry>, withheldDefinitions: Set<String>): Set<String> {
        if (withheldDefinitions.isEmpty()) return emptySet()
        val withheld = entries.filter { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS &&
            isWithheldDefinition(it.entityId, it.payload, withheldDefinitions)
        }
        if (withheld.isNotEmpty()) readerSettingsDatabase.discardQueuedSettings(withheld, Clock.System.now().toString())
        return withheld.mapTo(mutableSetOf()) { it.mutationId }
    }

    private fun isWithheldDefinition(key: String, payload: String, withheldDefinitions: Set<String>): Boolean {
        if (withheldDefinitions.isEmpty() || !key.startsWith(AppPreferenceSyncPolicy.ROW_PREFIX)) return false
        val name = AppPreferenceSyncPolicy.decodeRow(payload)?.first ?: return false
        return name in withheldDefinitions && key == AppPreferenceSyncPolicy.rowKey(name)
    }

    suspend fun applyRemote(payload: JsonElement, revision: Long, cloudUserId: String) {
        val remote = payload.decodeReaderSetting() ?: return
        if (!remote.settingKey.isCloudSyncable(remote.value)) return

        val pendingLocally = syncOutboxDatabase.getPendingIncludingUnassigned(cloudUserId)
            .any { entry ->
                entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS &&
                    entry.entityId == remote.settingKey
            }
        if (pendingLocally) return

        val current = readerSettingsDatabase.getAll().firstOrNull { it.key == remote.settingKey }
        if (current?.remoteRevision?.let { it >= revision } == true) return
        // A custom font file is local-only. Do not replace its selection with a
        // portable font arriving from another device.
        if (remote.settingKey == ReaderSettingSync.FONT_FAMILY_KEY && current != null && !current.isCloudSyncable()) return
        val remoteValue = json.encodeToString(remote.value)
        if (current != null && current.deletedAt == null && laterFinishMark(current.key, current.value, remoteValue).let { it != null && it != remoteValue }) {
            // The local hand mark is the later one: keep it and send it on top of this revision.
            // One transaction: a row marked at this revision with nothing queued would never be sent.
            readerSettingsDatabase.upsertSettingsWithMutations(
                listOf(
                    ReaderSettingsMutation(
                        settings = current.copy(remoteRevision = revision),
                        outboxEntry = SyncOutboxEntry.new(
                            entityType = SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS,
                            entityId = current.key,
                            operation = SyncOutboxEntry.OPERATION_UPSERT,
                            payload = current.value,
                            baseRevision = revision,
                            cloudUserId = cloudUserId,
                        ),
                    ),
                ),
            )
            return
        }

        readerSettingsDatabase.upsertSettings(
            listOf(
                ReaderSettingsEntity(
                    key = remote.settingKey,
                    value = remoteValue,
                    remoteRevision = revision,
                    deletedAt = null,
                ),
            ),
        )
    }

    /**
     * [applyRemote] for the rows of one pull page that are neither hand finish marks nor the font (app preference rows):
     * one read of the queue, one read of the table and one write, not three database round trips per row.
     */
    suspend fun applyRemoteBatch(
        changes: List<Pair<JsonElement, Long>>,
        cloudUserId: String,
        withheldDefinitions: suspend () -> Set<String> = { emptySet() },
    ) {
        val pulled = changes.mapNotNull { (payload, revision) ->
            payload.decodeReaderSetting()?.takeIf { it.settingKey.isCloudSyncable(it.value) }?.let { it to revision }
        }
        if (pulled.isEmpty()) return
        val pulledKeys = pulled.mapTo(mutableSetOf()) { it.first.settingKey }
        var queued = syncOutboxDatabase.getPendingIncludingUnassigned(cloudUserId).filter {
            it.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS && it.entityId in pulledKeys
        }
        val table = readerSettingsDatabase.getAll().associateByTo(mutableMapOf()) { it.key }
        // A retirement can wait on SQL while another source becomes ambiguous. Every retry removes entries from this batch.
        while (queued.isNotEmpty()) {
            val discarded = discardWithheld(queued, withheldDefinitions())
            if (discarded.isEmpty()) break
            queued = queued.filterNot { it.mutationId in discarded }
        }
        // A queued value that is the very value the account holds sends nothing new (QA-BUG-0623): the row takes the pulled revision and the entry goes.
        val latest = pulled.groupBy { it.first.settingKey }.mapValues { (_, same) -> same.maxBy { it.second } }
        val redundant = queued.filter { entry ->
            val (remote, _) = latest[entry.entityId] ?: return@filter false
            val encoded = json.encodeToString(remote.value)
            entry.state == SyncOutboxEntry.STATE_PENDING && entry.operation == SyncOutboxEntry.OPERATION_UPSERT && entry.payload == encoded &&
                table[entry.entityId]?.let { it.deletedAt == null && it.value == encoded } == true
        }
        redundant.forEach { syncOutboxDatabase.delete(it.mutationId) }
        queued = queued - redundant.toSet()
        val pending = queued.mapTo(mutableSetOf()) { it.entityId }
        val written = linkedMapOf<String, ReaderSettingsEntity>()
        for ((remote, revision) in pulled) {
            if (remote.settingKey in pending) continue
            if (table[remote.settingKey]?.remoteRevision?.let { it >= revision } == true) continue
            val row = ReaderSettingsEntity(remote.settingKey, json.encodeToString(remote.value), revision, deletedAt = null)
            table[remote.settingKey] = row
            written[remote.settingKey] = row
        }
        if (written.isNotEmpty()) readerSettingsDatabase.upsertSettings(written.values.toList())
    }

    /** Setting keys whose local edit the account has not answered yet: a queued row carries the new value under the old revision. */
    private val acceptedLock = Mutex()
    /** Account -> (row key -> payload), oldest first: an answer is only ever given to a pass of its own account. */
    private val accepted = mutableMapOf<String, LinkedHashMap<String, String>>()

    /**
     * What the server accepted since the last call: row key -> the row exactly as that push sent it. This is the only word of the
     * server about an edit ([SyncedDefinitions.pushConfirmed]); nothing is inferred from local rows. Kept in memory: lost with the
     * process, the mark then stays until the account's own row comes back.
     */
    suspend fun takeAccepted(cloudUserId: String? = null): Map<String, String> = acceptedLock.withLock {
        if (cloudUserId == null) accepted.values.flatMap { it.entries }.associate { it.key to it.value }.also { accepted.clear() }
        else accepted.remove(cloudUserId)?.toMap().orEmpty()
    }

    /** Drops the accepted answers of every account but [cloudUserId] (null: of all): sign-out, or a switch to another profile (QA-BUG-3504). */
    suspend fun retainAccepted(cloudUserId: String?) = acceptedLock.withLock { accepted.keys.retainAll(setOfNotNull(cloudUserId)) }

    suspend fun onAccepted(entry: SyncOutboxEntry, response: SyncMutationResponse) {
        // The answer is "accepted" with or without a revision: either way the server holds the row as sent.
        acceptedLock.withLock {
            val rows = accepted.getOrPut(entry.cloudUserId.orEmpty()) { LinkedHashMap() }
            rows.remove(entry.entityId) // re-inserted last: the oldest answer is the one dropped at the cap (its mark then waits for the own row)
            rows[entry.entityId] = entry.payload
            if (rows.size > ACCEPTED_MAX_SIZE) rows.remove(rows.keys.first())
            if (rows.size >= ACCEPTED_WARN_SIZE) Logger.withTag("ReaderSettingsSync").d { "accepted answers waiting for markAccepted: ${rows.size}" }
        }
        val revision = response.revision ?: return
        val local = readerSettingsDatabase.getAll().firstOrNull { it.key == entry.entityId } ?: return
        readerSettingsDatabase.upsertSettings(listOf(local.copy(remoteRevision = revision)))
    }

    /**
     * Keep the local edit and rebase it on the server revision after a concurrent write; for a
     * hand finish mark, the later mark is kept instead.
     */
    suspend fun onConflict(entry: SyncOutboxEntry, response: SyncMutationResponse) {
        val local = readerSettingsDatabase.getAll().firstOrNull { it.key == entry.entityId } ?: return
        val remote = response.payload
            ?.let { payload -> json.decodeFromString<JsonElement>(payload).decodeReaderSetting() }
        val remoteRevision = response.revision ?: remote?.remoteRevision
        val remoteValue = remote?.value?.let { json.encodeToString(it) }
        if (remoteRevision != null && remoteValue != null && laterFinishMark(local.key, local.value, remoteValue) == remoteValue) {
            readerSettingsDatabase.upsertSettings(listOf(local.copy(value = remoteValue, remoteRevision = remoteRevision)))
            return
        }
        if (remoteRevision != null) {
            readerSettingsDatabase.upsertSettings(listOf(local.copy(remoteRevision = remoteRevision)))
        }
        if (!local.isCloudSyncable()) return

        syncOutboxDatabase.enqueue(
            SyncOutboxEntry.new(
                entityType = SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS,
                entityId = local.key,
                operation = SyncOutboxEntry.OPERATION_UPSERT,
                payload = local.value,
                baseRevision = remoteRevision,
                cloudUserId = entry.cloudUserId,
            ),
        )
    }

    /**
     * For a hand finish mark, whichever of the two values holds the later mark by
     * [BookFinishMarks.latest] (the server's when both are the same); null for any other setting.
     */
    private fun laterFinishMark(key: String, local: String, remote: String): String? {
        val localMark = BookFinishMarks.decode(key, local)?.second ?: return null
        // shortcut: a server mark this build cannot read loses to the local one; revisit if the mark format changes.
        val remoteMark = BookFinishMarks.decode(key, remote)?.second ?: return local
        return if (BookFinishMarks.latest(listOf(remoteMark, localMark)) == remoteMark) remote else local
    }

    private fun JsonElement.decodeReaderSetting(): ParrotCloudReaderSettingPayload? = try {
        json.decodeFromJsonElement<ParrotCloudReaderSettingPayload>(this)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun SyncOutboxEntry.isCloudSyncable(): Boolean {
        if (entityType != SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS) return true
        val value = runCatching { json.parseToJsonElement(payload) }.getOrNull() ?: return false
        return entityId.isCloudSyncable(value)
    }

    private fun ReaderSettingsEntity.isCloudSyncable(): Boolean {
        val parsedValue = runCatching { json.parseToJsonElement(value) }.getOrNull() ?: return false
        return key.isCloudSyncable(parsedValue)
    }

    // push_reader_settings also rejects a key of any other shape, and a rejected entry would be
    // retried forever.
    private fun String.isCloudSyncable(value: JsonElement): Boolean =
        SERVER_KEY.matches(this) && ReaderSettingSync.isPortable(this, json.encodeToString(value))

    private companion object {
        const val ACCEPTED_WARN_SIZE = 20
        const val ACCEPTED_MAX_SIZE = 256
        val SERVER_KEY = Regex("^[A-Za-z][A-Za-z0-9_]{0,127}$")
    }
}

@Serializable
internal data class ParrotCloudReaderSettingPayload(
    @SerialName("setting_key")
    val settingKey: String,
    val value: JsonElement,
    @SerialName("remote_revision")
    val remoteRevision: Long? = null,
)
