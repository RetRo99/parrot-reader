package com.retro99.reader.data.source

import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.toReaderSettingsMutation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ReaderSettingsCloudSyncPolicyTest {
    private fun mutation(key: String, value: String) = ReaderSettingsEntity(
        key = key,
        value = value,
        remoteRevision = null,
        deletedAt = null,
    ).toReaderSettingsMutation()

    @Test
    fun `charging preparation setting persists without creating a sync outbox mutation`() {
        assertNull(mutation("prepare_upcoming_while_charging", "true").outboxEntry)
    }

    @Test
    fun `this phone's prepare keys never create a sync outbox mutation`() {
        assertNull(mutation("prepare_upcoming_while_charging_chosen", "true").outboxEntry)
        assertNull(mutation("device_voice_listened_here", "true").outboxEntry)
        assertNull(mutation("prepare_auto_on_notice", "\"pending\"").outboxEntry)
    }

    @Test
    fun `the account-wide listened flag is synced`() {
        assertNotNull(mutation("has_listened_with_device_voice", "true").outboxEntry)
    }

    @Test
    fun `built-in fonts sync and custom fonts stay on this device`() {
        assertNotNull(mutation("font_family", "\"Literata\"").outboxEntry)
        assertNull(mutation("font_family", "\"My Font.ttf\"").outboxEntry)
        assertNull(mutation("tts_voice_id", "\"en-us-x\"").outboxEntry)
    }

    @Test
    fun `a synced setting is queued with its value and revision`() {
        val entry = assertNotNull(
            ReaderSettingsEntity("font_size", "18", remoteRevision = 5, deletedAt = null)
                .toReaderSettingsMutation(cloudUserId = "user-1").outboxEntry,
        )
        assertEquals("font_size" to "18", entry.entityId to entry.payload)
        assertEquals(5L, entry.baseRevision)
        assertEquals("user-1", entry.cloudUserId)
    }
}
