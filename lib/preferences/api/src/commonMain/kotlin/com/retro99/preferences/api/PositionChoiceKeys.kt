package com.retro99.preferences.api

/**
 * Remembered position choices (see PositionChoiceStore), with an index of their keys because
 * [Preferences] cannot list keys; this lets sign-out clear them.
 * shortcut: a deleted book keeps its one small key until sign-out, since book deletion has no hook into preferences; add one there if it matters.
 */
object PositionChoiceKeys {
    private val index = PreferencesKey.PositionChoiceIndex

    private fun lines(preferences: Preferences): List<String> =
        preferences.getStringOrNull(index).orEmpty().lines().filter { it.isNotBlank() }

    fun put(preferences: Preferences, serverId: String, bookUuid: String, value: String) {
        val entry = "$serverId\t$bookUuid"
        val all = lines(preferences)
        if (entry !in all) preferences.putString(index, (all + entry).joinToString("\n"))
        preferences.putString(PreferencesKey.PositionChoice(serverId, bookUuid), value)
    }

    /** Every choice, or only those of one server. */
    fun clear(preferences: Preferences, serverId: String? = null) {
        val (removed, kept) = lines(preferences).partition { serverId == null || it.substringBefore('\t') == serverId }
        removed.forEach {
            preferences.remove(PreferencesKey.PositionChoice(it.substringBefore('\t'), it.substringAfter('\t')))
        }
        if (kept.isEmpty()) preferences.remove(index) else preferences.putString(index, kept.joinToString("\n"))
    }
}
