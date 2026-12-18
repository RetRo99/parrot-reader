package com.retro99.books.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a smart shelf rule matches on. [id] is what the rules JSON stores. */
enum class SmartField(val id: String) {
    Author("author"), Series("series"), Tag("tag"), Format("format"), State("state"), Source("source"), Added("added");

    companion object {
        fun fromId(id: String): SmartField? = entries.firstOrNull { it.id == id }
    }
}

/** Stored values for the fixed fields (names for Author, Series and Tag are the names themselves). */
object SmartValues {
    const val FORMAT_EBOOK = "ebook"
    const val FORMAT_AUDIOBOOK = "audiobook"
    const val FORMAT_READALOUD = "readaloud"
    const val STATE_NOT_STARTED = "not_started"
    const val STATE_READING = "reading"
    const val STATE_FINISHED = "finished"
    const val SOURCE_DEVICE = "device"
    const val SOURCE_CLOUD = "cloud"
    const val SOURCE_STORYTELLER = "storyteller"
    const val SOURCE_ABS = "abs"
    const val SOURCE_DROPBOX = "dropbox"

    /** Added: the number of days back. */
    val ADDED_DAYS = listOf("7", "30", "90", "365")
}

/** "<field> is any of <values>". */
@Serializable
data class SmartRule(val field: String, val values: List<String>)

val SmartRule.smartField: SmartField? get() = SmartField.fromId(field)

/** A saved rule filter with a name; books join and leave by themselves. */
data class SmartShelf(val id: String, val name: String, val matchAll: Boolean, val rules: List<SmartRule>)

@Serializable
private data class SmartRulesJson(val v: Int = SMART_RULES_VERSION, val rules: List<SmartRule> = emptyList())

private const val SMART_RULES_VERSION = 1

/**
 * Most bytes a smart shelf's rules JSON may take: the whole row must fit Parrot Cloud's 3072-byte
 * payload with a 200-character name (ParrotCloudShelvesSyncTest checks the sum).
 */
const val SMART_RULES_MAX_BYTES = 1500

private val rulesJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

fun encodeSmartRules(rules: List<SmartRule>): String =
    rulesJson.encodeToString(SmartRulesJson.serializer(), SmartRulesJson(rules = rules))

/** Rules this app knows; a newer version or an unknown field is left out rather than guessed at. */
fun decodeSmartRules(json: String): List<SmartRule> =
    runCatching { rulesJson.decodeFromString(SmartRulesJson.serializer(), json) }.getOrNull()
        ?.takeIf { it.v <= SMART_RULES_VERSION }
        ?.rules?.filter { it.smartField != null && it.values.isNotEmpty() }
        .orEmpty()

/** True when the rules fit Parrot Cloud's payload limit. */
fun smartRulesFit(rules: List<SmartRule>): Boolean = encodeSmartRules(rules).encodeToByteArray().size <= SMART_RULES_MAX_BYTES
