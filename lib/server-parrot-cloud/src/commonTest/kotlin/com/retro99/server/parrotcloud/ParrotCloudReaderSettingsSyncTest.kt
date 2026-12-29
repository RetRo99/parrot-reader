package com.retro99.server.parrotcloud

import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookFinishMarks
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.ReaderSettingsMutation
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ParrotCloudReaderSettingsSyncTest {
    @Test
    fun backfillQueuesPortableUnversionedSettingsButNotDeviceSpecificValues() = runTest {
        val settings = SettingsDatabase(
            listOf(
                setting("theme", "\"DARK\""),
                setting("font_family", "\"serif\""),
                setting("tts_voice_id", "\"platform-voice\""),
                setting("prepare_upcoming_while_charging", "true"),
            ),
        )
        val outbox = SettingsOutbox()
        val sync = ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox)

        sync.enqueueUnsynced("cloud-user")

        assertEquals(listOf("theme", "font_family"), outbox.entries.map { it.entityId })
    }

    @Test
    fun prepareKeysOfThisPhoneStayLocalButTheAccountListenedFlagSyncs() = runTest {
        val settings = SettingsDatabase(
            listOf(
                setting("prepare_upcoming_while_charging_chosen", "true"),
                setting("device_voice_listened_here", "true"),
                setting("prepare_auto_on_notice", "\"pending\""),
                setting("has_listened_with_device_voice", "true"),
            ),
        )
        val outbox = SettingsOutbox()
        val sync = ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox)

        sync.enqueueUnsynced("cloud-user")
        assertEquals(listOf("has_listened_with_device_voice"), outbox.entries.map { it.entityId })

        val pushed = sync.preparePush(
            listOf(
                mutation("device_voice_listened_here", "true", baseRevision = null),
                mutation("prepare_upcoming_while_charging_chosen", "true", baseRevision = null),
                mutation("prepare_auto_on_notice", "\"shown\"", baseRevision = null),
                mutation("has_listened_with_device_voice", "true", baseRevision = null),
            ),
        )
        assertEquals(listOf("has_listened_with_device_voice"), pushed.map { it.entityId })
    }

    @Test
    fun pulledPrepareKeysOfAnotherPhoneAreIgnored() = runTest {
        val settings = SettingsDatabase()
        val sync = ParrotCloudReaderSettingsSync(settings, SettingsOutbox())

        listOf("prepare_upcoming_while_charging_chosen", "device_voice_listened_here").forEach { key ->
            sync.applyRemote(
                payload = Json.parseToJsonElement("""{"setting_key":"$key","value":true}"""),
                revision = 1,
                cloudUserId = "cloud-user",
            )
        }
        sync.applyRemote(
            payload = Json.parseToJsonElement("""{"setting_key":"has_listened_with_device_voice","value":true}"""),
            revision = 2,
            cloudUserId = "cloud-user",
        )

        assertEquals(listOf(setting("has_listened_with_device_voice", "true", revision = 2)), settings.rows)
    }

    @Test
    fun backfillKeepsCustomFontSelectionOnDevice() = runTest {
        val settings = SettingsDatabase(listOf(setting("font_family", "\"local-family\"")))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).enqueueUnsynced("cloud-user")

        assertEquals(emptyList(), outbox.entries)
    }

    @Test
    fun pulledCloudSettingAppliesWhenNoLocalMutationIsPending() = runTest {
        val settings = SettingsDatabase()
        val sync = ParrotCloudReaderSettingsSync(settings, SettingsOutbox())

        sync.applyRemote(
            payload = Json.parseToJsonElement("""{"setting_key":"theme","value":"DARK"}"""),
            revision = 4,
            cloudUserId = "cloud-user",
        )

        assertEquals(setting("theme", "\"DARK\"", revision = 4), settings.rows.single())
    }

    @Test
    fun pulledSettingDoesNotOverwriteAQueuedLocalEdit() = runTest {
        val local = setting("theme", "\"DARK\"", revision = 2)
        val settings = SettingsDatabase(listOf(local))
        val outbox = SettingsOutbox().apply {
            enqueue(mutation("theme", "\"DARK\"", baseRevision = 2))
        }
        val sync = ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox)

        sync.applyRemote(
            payload = Json.parseToJsonElement("""{"setting_key":"theme","value":"LIGHT"}"""),
            revision = 3,
            cloudUserId = "cloud-user",
        )

        assertEquals(local, settings.rows.single())
    }

    @Test
    fun takingTheAcceptedAnswersOfOneAccountLeavesTheOthersAlone() = runTest {
        val sync = ParrotCloudReaderSettingsSync(SettingsDatabase(), SettingsOutbox())
        val ok = SyncMutationResponse("m", "accepted", null, null, null)
        sync.onAccepted(mutation("k1", "p1", null, user = "a"), ok)
        sync.onAccepted(mutation("k2", "p2", null, user = "b"), ok)

        assertEquals(mapOf("k1" to "p1"), sync.takeAccepted("a"))
        assertEquals(mapOf("k2" to "p2"), sync.takeAccepted("b"), "b's answer was not given to a's pass")
    }

    @Test
    fun retainingOneAccountDropsTheAcceptedAnswersOfEveryOther() = runTest {
        val sync = ParrotCloudReaderSettingsSync(SettingsDatabase(), SettingsOutbox())
        val ok = SyncMutationResponse("m", "accepted", null, null, null)
        sync.onAccepted(mutation("k1", "p1", null, user = "a"), ok)
        sync.onAccepted(mutation("k2", "p2", null, user = "b"), ok)

        sync.retainAccepted("b")
        assertEquals(emptyMap(), sync.takeAccepted("a"))
        assertEquals(mapOf("k2" to "p2"), sync.takeAccepted("b"))

        sync.onAccepted(mutation("k1", "p1", null, user = "a"), ok)
        sync.retainAccepted(null) // signed out: no account keeps any
        assertEquals(emptyMap(), sync.takeAccepted())
    }

    @Test
    fun theAcceptedAnswersStayBoundedUnderManyPushesAndKeepTheNewest() = runTest {
        val sync = ParrotCloudReaderSettingsSync(SettingsDatabase(), SettingsOutbox())
        val ok = SyncMutationResponse("m", "accepted", null, null, null)
        repeat(1000) { sync.onAccepted(mutation("k$it", "p$it", null), ok) }

        val kept = sync.takeAccepted("cloud-user")
        assertTrue(kept.size <= 256, "kept ${kept.size}")
        assertEquals("p999", kept["k999"], "the newest answer is kept")
    }

    @Test
    fun conflictPreservesLatestLocalValueAndQueuesItAgainstRemoteRevision() = runTest {
        val local = setting("theme", "\"DARK\"", revision = 2)
        val settings = SettingsDatabase(listOf(local))
        val outbox = SettingsOutbox()
        val sync = ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox)

        sync.onConflict(
            entry = mutation("theme", "\"DARK\"", baseRevision = 2),
            response = SyncMutationResponse(
                mutationId = "in-flight",
                status = "conflict",
                revision = 3,
                payload = """{"setting_key":"theme","value":"LIGHT","remote_revision":3}""",
                reason = "stale_reader_setting",
            ),
        )

        assertEquals(local.copy(remoteRevision = 3), settings.rows.single())
        assertEquals(1, outbox.entries.size)
        assertEquals("\"DARK\"", outbox.entries.single().payload)
        assertEquals(3L, outbox.entries.single().baseRevision)
    }

    @Test
    fun handFinishMarkIsPushedAndReadBackOnTheOtherDevice() = runTest {
        val value = BookFinishMarks.encode(BOOK_UUID, BookFinishMark(finished = true, atMillis = 1_792_269_989_018))
        val sender = ParrotCloudReaderSettingsSync(SettingsDatabase(), SettingsOutbox())

        val key = BookFinishMarks.key(BOOK_UUID)
        val pushed = sender.preparePush(listOf(mutation(key, value, baseRevision = null))).single()
        Json.parseToJsonElement(pushed.payload)
        // The server's push_reader_settings key rule.
        assertTrue(Regex("^[A-Za-z][A-Za-z0-9_]{0,127}$").matches(pushed.entityId))

        val receiver = SettingsDatabase()
        ParrotCloudReaderSettingsSync(receiver, SettingsOutbox()).applyRemote(
            payload = Json.parseToJsonElement("""{"setting_key":"$key","value":${pushed.payload}}"""),
            revision = 7,
            cloudUserId = "cloud-user",
        )

        val stored = receiver.rows.single()
        assertEquals(BOOK_UUID to BookFinishMark(true, 1_792_269_989_018), BookFinishMarks.decode(stored.key, stored.value))
    }

    @Test
    fun anOldHyphenKeyWithAPlainValueIsRewrittenQueuedAndCountedOnce() = runTest {
        val old = setting("book_mark_$BOOK_UUID", "finished:1000")
        val settings = SettingsDatabase(listOf(old))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).enqueueUnsynced("cloud-user")

        val key = BookFinishMarks.key(BOOK_UUID)
        assertEquals(key, outbox.entries.single().entityId)
        assertEquals("\"finished:1000:$BOOK_UUID\"", outbox.entries.single().payload)
        assertTrue(settings.rows.single { it.key == old.key }.deletedAt != null)
        val live = settings.rows.filter { it.deletedAt == null }
        assertEquals(listOf(BOOK_UUID to BookFinishMark(true, 1000)), live.mapNotNull { BookFinishMarks.decode(it.key, it.value) })

        // A second pass changes nothing.
        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).enqueueUnsynced("cloud-user")
        assertEquals(1, outbox.entries.size)
    }

    @Test
    fun whenBothKeysExistTheLaterMarkIsKept() = runTest {
        val settings = SettingsDatabase(
            listOf(
                setting("book_mark_$BOOK_UUID", "finished:9000"),
                setting(BookFinishMarks.key(BOOK_UUID), "\"unread:2000:$BOOK_UUID\""),
            ),
        )
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).enqueueUnsynced("cloud-user")

        assertEquals("\"finished:9000:$BOOK_UUID\"", outbox.entries.single().payload)
    }

    @Test
    fun aKeyTheServerWouldRejectIsQueuedOnlyUnderTheRewrittenKey() = runTest {
        val settings = SettingsDatabase(listOf(setting("book_mark_$BOOK_UUID", "\"finished:1000\"")))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).enqueueUnsynced("cloud-user")

        assertEquals(listOf(BookFinishMarks.key(BOOK_UUID)), outbox.entries.map { it.entityId })
    }

    @Test
    fun `an older offline finish loses its conflict to a later unread from another device`() = runTest {
        val key = BookFinishMarks.key(BOOK_UUID)
        val finishedAt10 = mark(finished = true, atMillis = TEN)
        val unreadAt11 = mark(finished = false, atMillis = ELEVEN)
        val settings = SettingsDatabase(listOf(setting(key, finishedAt10)))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).onConflict(mutation(key, finishedAt10, baseRevision = null), conflict(key, unreadAt11, revision = 5))

        assertEquals(setting(key, unreadAt11, revision = 5), settings.rows.single())
        assertTrue(outbox.entries.isEmpty())
    }

    @Test
    fun `a later offline mark wins its conflict over an older mark from another device`() = runTest {
        val key = BookFinishMarks.key(BOOK_UUID)
        val unreadAt11 = mark(finished = false, atMillis = ELEVEN)
        val settings = SettingsDatabase(listOf(setting(key, unreadAt11)))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).onConflict(mutation(key, unreadAt11, baseRevision = null), conflict(key, mark(finished = true, atMillis = TEN), revision = 5))

        assertEquals(setting(key, unreadAt11, revision = 5), settings.rows.single())
        assertEquals(unreadAt11, outbox.entries.single().payload)
        assertEquals(5L, outbox.entries.single().baseRevision)
    }

    @Test
    fun `marks made at the same moment settle on finished in a conflict`() = runTest {
        val key = BookFinishMarks.key(BOOK_UUID)
        val unread = mark(finished = false, atMillis = TEN)
        val finished = mark(finished = true, atMillis = TEN)
        val settings = SettingsDatabase(listOf(setting(key, unread)))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).onConflict(mutation(key, unread, baseRevision = null), conflict(key, finished, revision = 5))

        assertEquals(setting(key, finished, revision = 5), settings.rows.single())
        assertTrue(outbox.entries.isEmpty())
    }

    @Test
    fun `a pulled older mark does not replace a later local mark and the later one is sent again`() = runTest {
        val key = BookFinishMarks.key(BOOK_UUID)
        val unreadAt11 = mark(finished = false, atMillis = ELEVEN)
        val settings = SettingsDatabase(listOf(setting(key, unreadAt11, revision = 4)))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).applyRemote(pulled(key, mark(finished = true, atMillis = TEN)), revision = 5, cloudUserId = "cloud-user")

        assertEquals(setting(key, unreadAt11, revision = 5), settings.rows.single())
        assertEquals(unreadAt11, outbox.entries.single().payload)
        assertEquals(5L, outbox.entries.single().baseRevision)
    }

    @Test
    fun `a pulled later mark replaces an older local mark`() = runTest {
        val key = BookFinishMarks.key(BOOK_UUID)
        val unreadAt11 = mark(finished = false, atMillis = ELEVEN)
        val settings = SettingsDatabase(listOf(setting(key, mark(finished = true, atMillis = TEN), revision = 4)))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).applyRemote(pulled(key, unreadAt11), revision = 5, cloudUserId = "cloud-user")

        assertEquals(setting(key, unreadAt11, revision = 5), settings.rows.single())
        assertTrue(outbox.entries.isEmpty())
    }

    @Test
    fun `a pulled mark equal to the local one only takes its revision`() = runTest {
        val key = BookFinishMarks.key(BOOK_UUID)
        val finished = mark(finished = true, atMillis = TEN)
        val settings = SettingsDatabase(listOf(setting(key, finished, revision = 4)))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).applyRemote(pulled(key, finished), revision = 5, cloudUserId = "cloud-user")

        assertEquals(setting(key, finished, revision = 5), settings.rows.single())
        assertTrue(outbox.entries.isEmpty())
    }

    @Test
    fun `a pulled mark for a book with no local mark is stored`() = runTest {
        val key = BookFinishMarks.key(BOOK_UUID)
        val finished = mark(finished = true, atMillis = TEN)
        val settings = SettingsDatabase()
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).applyRemote(pulled(key, finished), revision = 5, cloudUserId = "cloud-user")

        assertEquals(setting(key, finished, revision = 5), settings.rows.single())
        assertTrue(outbox.entries.isEmpty())
    }

    @Test
    fun `a local mark is sent again when the server row holds no readable mark`() = runTest {
        val key = BookFinishMarks.key(BOOK_UUID)
        val finished = mark(finished = true, atMillis = TEN)
        val settings = SettingsDatabase(listOf(setting(key, finished)))
        val outbox = SettingsOutbox()

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).onConflict(mutation(key, finished, baseRevision = null), conflict(key, "\"garbage\"", revision = 5))

        assertEquals(setting(key, finished, revision = 5), settings.rows.single())
        assertEquals(finished, outbox.entries.single().payload)
    }

    @Test
    fun aQueuedValueEqualToThePulledOneIsNotSentAgainButADifferentOneStays() = runTest {
        val settings = SettingsDatabase(listOf(setting("theme", "\"DARK\""), setting("font_family", "\"serif\"")))
        val outbox = SettingsOutbox()
        outbox.enqueue(mutation("theme", "\"DARK\"", null).copy(mutationId = "m1", state = SyncOutboxEntry.STATE_PENDING))
        outbox.enqueue(mutation("font_family", "\"serif\"", null).copy(mutationId = "m2", state = SyncOutboxEntry.STATE_PENDING))

        ParrotCloudReaderSettingsSync(settings.also { it.outbox = outbox }, outbox).applyRemoteBatch(
            listOf(pulled("theme", "\"DARK\"") to 2L, pulled("font_family", "\"mono\"") to 2L), "cloud-user",
        )

        assertEquals(listOf("font_family"), outbox.entries.map { it.entityId }, "the identical value is not queued again; a different one is still this phone's edit")
        assertEquals(2L, settings.rows.first { it.key == "theme" }.remoteRevision)
        assertEquals("\"serif\"", settings.rows.first { it.key == "font_family" }.value)
    }

    private fun mark(finished: Boolean, atMillis: Long) = BookFinishMarks.encode(BOOK_UUID, BookFinishMark(finished, atMillis))

    private fun pulled(key: String, value: String) = Json.parseToJsonElement("""{"setting_key":"$key","value":$value}""")

    private fun conflict(key: String, value: String, revision: Long) = SyncMutationResponse(
        mutationId = "in-flight",
        status = "conflict",
        revision = revision,
        payload = """{"setting_key":"$key","value":$value,"remote_revision":$revision}""",
        reason = "stale_reader_setting",
    )

    private fun setting(key: String, value: String, revision: Long? = null) =
        ReaderSettingsEntity(key, value, revision, deletedAt = null)

    private fun mutation(key: String, value: String, baseRevision: Long?, user: String = "cloud-user") = SyncOutboxEntry(
        mutationId = "in-flight",
        cloudUserId = user,
        entityType = SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS,
        entityId = key,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = value,
        baseRevision = baseRevision,
        createdAt = "2026-10-07T12:00:00Z",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        state = SyncOutboxEntry.STATE_DISPATCHED,
    )

    private class SettingsDatabase(initial: List<ReaderSettingsEntity> = emptyList()) : ReaderSettingsDatabase {
        val rows = initial.toMutableList()

        override suspend fun getAll(): List<ReaderSettingsEntity> = rows.toList()

        override fun observeAll(): Flow<List<ReaderSettingsEntity>> = flowOf(rows.toList())

        override suspend fun upsertSettings(settings: List<ReaderSettingsEntity>) {
            settings.forEach { setting ->
                rows.removeAll { it.key == setting.key }
                rows += setting
            }
        }

        /** Where mutations' outbox entries go, as the real database writes both in one transaction. */
        var outbox: SettingsOutbox? = null

        override suspend fun upsertSettingsWithMutations(mutations: List<ReaderSettingsMutation>) {
            upsertSettings(mutations.map { it.settings })
            mutations.mapNotNull { it.outboxEntry }.forEach { outbox?.enqueue(it) }
        }
    }

    private class SettingsOutbox : SyncOutboxDatabase {
        val entries = mutableListOf<SyncOutboxEntry>()

        override suspend fun enqueue(entry: SyncOutboxEntry) {
            entries.removeAll {
                it.cloudUserId == entry.cloudUserId &&
                    it.entityType == entry.entityType &&
                    it.entityId == entry.entityId &&
                    it.state == SyncOutboxEntry.STATE_PENDING
            }
            entries += entry
        }

        override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
        override suspend fun getPending(cloudUserId: String) = entries.filter { it.cloudUserId == cloudUserId }
        override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
        override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
        override suspend fun markDispatched(mutationId: String) = Unit
        override suspend fun markConflict(mutationId: String, error: String) = Unit
        override suspend fun delete(mutationId: String) { entries.removeAll { it.mutationId == mutationId } }
        override suspend fun deleteByEntityType(entityType: String) { entries.removeAll { it.entityType == entityType } }
        override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) = Unit
        override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = enqueue(entry)
        override suspend fun clearAllData() { entries.clear() }

        override suspend fun getPendingIncludingUnassigned(cloudUserId: String) = entries.filter {
            it.cloudUserId == cloudUserId || it.cloudUserId == null
        }
    }

    private companion object {
        const val BOOK_UUID = "78d8476e-0221-43ce-9207-4ffebcbb99fb"
        const val TEN = 1_792_317_600_000L
        const val ELEVEN = TEN + 3_600_000L
    }
}
