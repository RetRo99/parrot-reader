package com.retro99.reader.data.model

import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.reader.domain.ReaderPlaybackSpeed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReaderSettingsJsonCodecTest {
    @kotlin.test.Test
    fun oldPinnedSpeedIsRepairedWithoutChangingOtherSettingsOrRevision() {
        val speed = com.retro99.database.api.reader.ReaderSettingsEntity("readingSpeedWpm", "1000", remoteRevision = 7, deletedAt = null)
        val entries = listOf(speed)
        kotlin.test.assertEquals(200, ReaderSettingsJsonCodec.decode(entries).readingSpeedWpm)
        kotlin.test.assertEquals(listOf(speed.copy(value = "200")), ReaderSettingsJsonCodec.readingSpeedRepairs(entries))
        kotlin.test.assertEquals(emptyList(), ReaderSettingsJsonCodec.readingSpeedRepairs(listOf(speed.copy(value = "250"))))
    }

    @Test
    fun `decode returns defaults when nothing is stored`() {
        assertEquals(ReaderSettingsLocalModel(), ReaderSettingsJsonCodec.decode(emptyList()))
        assertEquals(false, ReaderSettingsJsonCodec.decode(emptyList()).prepareUpcomingWhileCharging)
    }

    @Test
    fun `decode merges stored settings over defaults`() {
        val stored = listOf(
            entity(key = "font_size", value = "2.5"),
            entity(key = "theme", value = "\"DARK\""),
        )

        val decoded = ReaderSettingsJsonCodec.decode(stored)

        assertEquals(2.5, decoded.fontSize)
        assertEquals("DARK", decoded.theme)
        assertEquals(ReaderSettingsLocalModel().fontFamily, decoded.fontFamily)
    }

    @Test
    fun `decode ignores unknown keys and invalid values`() {
        val stored = listOf(
            entity(key = "not_a_setting", value = "\"ignored\""),
            entity(key = "font_size", value = "not json"),
            entity(key = "line_height", value = "2.0"),
        )

        val decoded = ReaderSettingsJsonCodec.decode(stored)

        assertEquals(expected = 2.0f, actual = decoded.lineHeight, absoluteTolerance = 0.0001f)
        assertEquals(ReaderSettingsLocalModel().fontSize, decoded.fontSize)
    }

    @Test
    fun `encodeDiff returns nothing when settings match stored`() {
        val settings = ReaderSettingsLocalModel(fontSize = 1.5, theme = "DARK")
        val stored = ReaderSettingsJsonCodec.encodeAll(settings)

        assertTrue(ReaderSettingsJsonCodec.encodeDiff(settings = settings, stored = stored).isEmpty())
    }

    @Test
    fun `encodeDiff returns only changed settings and preserves revision`() {
        val stored = ReaderSettingsJsonCodec.encodeAll(ReaderSettingsLocalModel())
            .map { entry ->
                if (entry.key == "theme") entry.copy(remoteRevision = 7L) else entry
            }

        val changed = ReaderSettingsJsonCodec.encodeDiff(
            settings = ReaderSettingsLocalModel(theme = "DARK"),
            stored = stored,
        )

        assertEquals(1, changed.size)
        assertEquals("theme", changed.single().key)
        assertEquals("\"DARK\"", changed.single().value)
        assertEquals(7L, changed.single().remoteRevision)
    }

    @Test
    fun `playback speed writes only its setting and keeps the cloud revision`() {
        val font = entity("font_size", "2.5").copy(remoteRevision = 12L)
        for (setting in ReaderPlaybackSpeed.entries) {
            val original = ReaderSettingsJsonCodec.encodeAll(ReaderSettingsLocalModel())
            val key = when (setting) {
                ReaderPlaybackSpeed.Audiobook -> "audiobook_speed"
                ReaderPlaybackSpeed.Narration -> "playback_speed"
                ReaderPlaybackSpeed.ReadAloud -> "tts_rate"
            }
            val saved = original.single { it.key == key }.copy(remoteRevision = 7L)
            val change = ReaderSettingsJsonCodec.encodePlaybackSpeed(setting, 1.5f, listOf(font, saved))
            assertEquals(saved.copy(value = "1.5"), change)
            val decoded = ReaderSettingsJsonCodec.decode(listOf(font, checkNotNull(change)))
            assertEquals(2.5, decoded.fontSize)
            assertEquals(1.5f, setting.read(decoded.toDomain()))
            assertEquals(null, ReaderSettingsJsonCodec.encodePlaybackSpeed(setting, 1.5f, listOf(font, change)))
        }
    }

    @Test
    fun `encodeAll covers every serialized setting`() {
        val encoded = ReaderSettingsJsonCodec.encodeAll(ReaderSettingsLocalModel())

        assertTrue(encoded.any { entry -> entry.key == "font_size" })
        assertTrue(encoded.any { entry -> entry.key == "tts_voice_id" })
        assertTrue(encoded.any { entry -> entry.key == "prepare_upcoming_while_charging" })
        assertTrue(encoded.size > 30)
    }

    @Test
    fun `pages per screen keeps one or two and reads anything else as by the width`() {
        fun pages(value: String) = ReaderSettingsJsonCodec.decode(listOf(entity(key = "pages_per_screen", value = value))).toDomain().pagesPerScreen

        assertEquals(1, pages("1"))
        assertEquals(2, pages("2"))
        assertEquals(null, pages("3"))
        assertEquals(null, pages("null"))
        assertEquals(null, ReaderSettingsJsonCodec.decode(emptyList()).toDomain().pagesPerScreen)
    }

    /** QA-BUG-2700 suspect 4a: edge taps need tapNavigationEnabled; nothing but an explicit stored false may turn it off. */
    @Test
    fun `tap navigation is on for a new user and for an upgraded user without the key`() {
        assertEquals(true, ReaderSettingsJsonCodec.decode(emptyList()).tapNavigationEnabled)
        val upgraded = listOf(entity(key = "font_size", value = "2.5"), entity(key = "theme", value = "\"DARK\""))
        assertEquals(true, ReaderSettingsJsonCodec.decode(upgraded).tapNavigationEnabled)
        assertEquals(true, ReaderSettingsJsonCodec.decode(upgraded).toDomain().tapNavigationEnabled)
    }

    @Test
    fun `tap navigation stays on for a null or unreadable stored value`() {
        for (raw in listOf("null", "\"off\"", "{", "")) {
            assertEquals(true, ReaderSettingsJsonCodec.decode(listOf(entity("tap_navigation_enabled", raw))).tapNavigationEnabled, raw)
        }
    }

    @Test
    fun `tap navigation is off only for a stored false and a fresh install writes true`() {
        assertEquals(false, ReaderSettingsJsonCodec.decode(listOf(entity("tap_navigation_enabled", "false"))).tapNavigationEnabled)
        val written = ReaderSettingsJsonCodec.encodeAll(ReaderSettingsLocalModel()).single { it.key == "tap_navigation_enabled" }
        assertEquals("true", written.value)
    }

    @Test
    fun `a deleted tap navigation entry synced from another phone does not turn it off`() {
        val deleted = entity("tap_navigation_enabled", "false").copy(deletedAt = "2026-11-29T10:00:00Z")
        assertEquals(true, ReaderSettingsJsonCodec.decode(listOf(deleted)).tapNavigationEnabled)
    }

    /** QA-BUG-2700 round 3: a deleted row is skipped, but a one-way flag that was true stays true. */
    @Test
    fun `a deleted row cannot take back a one-way listened flag`() {
        val deleted = entity("has_listened_with_device_voice", "true").copy(deletedAt = "2026-11-29T10:00:00Z")
        assertEquals(true, ReaderSettingsJsonCodec.decode(listOf(deleted)).hasListenedWithDeviceVoice)
        val chosen = entity("prepare_upcoming_while_charging_chosen", "true").copy(deletedAt = "2026-11-29T10:00:00Z")
        assertEquals(true, ReaderSettingsJsonCodec.decode(listOf(chosen)).prepareUpcomingWhileChargingChosen)
        val listenedHere = entity("device_voice_listened_here", "true").copy(deletedAt = "2026-11-29T10:00:00Z")
        assertEquals(true, ReaderSettingsJsonCodec.decode(listOf(listenedHere)).deviceVoiceListenedHere)
    }

    @Test
    fun `a deleted row still gives every other setting back its default`() {
        val deleted = entity("font_size", "2.5").copy(deletedAt = "2026-11-29T10:00:00Z")
        assertEquals(ReaderSettingsLocalModel().fontSize, ReaderSettingsJsonCodec.decode(listOf(deleted)).fontSize)
    }

    private fun entity(key: String, value: String): ReaderSettingsEntity {
        return ReaderSettingsEntity(
            key = key,
            value = value,
            remoteRevision = null,
            deletedAt = null,
        )
    }
}
