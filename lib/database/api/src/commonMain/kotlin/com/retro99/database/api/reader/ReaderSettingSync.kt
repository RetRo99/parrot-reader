package com.retro99.database.api.reader

import com.retro99.base.bundledReaderFonts
import com.retro99.database.api.sync.SyncOutboxEntry

/**
 * Which reader settings go to Parrot Cloud. The server keeps the same lists
 * (supabase/migrations/20261008000000_parrot_cloud_reader_settings.sql): change both together.
 */
object ReaderSettingSync {
    const val FONT_FAMILY_KEY = "font_family"

    /** This phone's choices; has_listened_with_device_voice is account-wide and syncs. */
    val LOCAL_ONLY_KEYS = setOf(
        "tts_voice_id",
        "prepare_upcoming_while_charging",
        "prepare_upcoming_while_charging_chosen",
        "device_voice_listened_here",
        "prepare_auto_on_notice",
    )

    /** Built-in fonts, as stored JSON strings; custom fonts are on this device only. */
    val PORTABLE_FONT_FAMILY_VALUES = setOf(
        "\"default\"",
        "\"serif\"",
        "\"sans-serif\"",
        "\"cursive\"",
        "\"fantasy\"",
        "\"monospace\"",
        "\"AccessibleDfA\"",
        "\"IA Writer Duospace\"",
        "\"OpenDyslexic\"",
    ) + bundledReaderFonts.map { "\"${it.cssFamily}\"" }

    /** Whether the setting [key] with the stored JSON [value] goes to Parrot Cloud. */
    fun isPortable(key: String, value: String): Boolean = when (key) {
        in LOCAL_ONLY_KEYS -> false
        FONT_FAMILY_KEY -> value in PORTABLE_FONT_FAMILY_VALUES
        else -> true
    }
}

/** A setting write: the row, with an outbox entry when the setting goes to Parrot Cloud. */
fun ReaderSettingsEntity.toReaderSettingsMutation(cloudUserId: String? = null): ReaderSettingsMutation =
    ReaderSettingsMutation(
        settings = this,
        outboxEntry = if (ReaderSettingSync.isPortable(key, value)) {
            SyncOutboxEntry.new(
                entityType = SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS,
                entityId = key,
                operation = SyncOutboxEntry.OPERATION_UPSERT,
                payload = value,
                baseRevision = remoteRevision,
                cloudUserId = cloudUserId,
            )
        } else {
            null
        },
    )
