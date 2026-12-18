package com.retro99.onboarding.ui

private const val SEALED_PREFIX = "parrot.sealed.v1:"
private val profileKey = Regex("^user_[^_]+_")
private val idKeys = listOf("cloud_session_account_", "cloud_reauthentication_account_", "cloud_session_", "sync_cursor_")
private val part = Regex("[^:_]+")
private val looksLikeAnId = Regex("[0-9@-]")

/**
 * Key names with profile and account ids masked, sorted: for the debug key dump (names only, never values).
 * Known prefixes hide their id; after that any part (between `_` or `:`) holding a digit, `-` or `@` is taken for an id.
 * shortcut: a plain-word id such as `default` stays visible, fine for a debug-only dump of ids the app generates.
 */
fun maskKeyNames(names: Set<String>): List<String> = names.map { name ->
    val prefix = if (name.startsWith(SEALED_PREFIX)) SEALED_PREFIX else ""
    val rest = name.removePrefix(prefix)
    val known = idKeys.firstOrNull { rest.startsWith(it) }?.let { "$it*" } ?: rest.replace(profileKey, "user_*_")
    prefix + known.replace(part) { if (looksLikeAnId.containsMatchIn(it.value)) "*" else it.value }
}.sorted()
