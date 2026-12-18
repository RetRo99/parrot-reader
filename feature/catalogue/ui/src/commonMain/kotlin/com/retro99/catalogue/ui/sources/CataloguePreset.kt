package com.retro99.catalogue.ui.sources

import kotlinx.serialization.json.Json
import com.retro99.server.api.PublicCatalogueSources
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class CataloguePreset(
    val id: String,
    val name: String,
    val address: String,
    val description: String,
    val shortDescription: String,
    val accountLabel: String,
    val needsAccount: Boolean,
    val termsUrl: String?,
    val listEntriesAreBooks: Boolean = false,
    /** Used instead of the search address the catalogue advertises. HTTPS only. */
    val searchTemplate: String? = null,
) {
    val publicSourceId: String get() = PublicCatalogueSources.idFor(id)
    fun matchesAddress(value: String): Boolean =
        address.trimEnd('/') == value.trimEnd('/') ||
            PublicCatalogueSources.find(publicSourceId)?.let { PublicCatalogueSources.matchesAddress(it, value) } == true

    val host: String get() = catalogueDisplayHost(address)
}

internal fun catalogueDisplayHost(address: String): String = address
    .removeScheme()
    .substringBefore('/')
    .substringBefore('?')
    .substringBefore('#')
    .substringAfterLast('@')
    .lowercase()
    .removePrefix("www.")

private fun String.removeScheme(): String = when {
    startsWith("https://", ignoreCase = true) -> drop("https://".length)
    startsWith("http://", ignoreCase = true) -> drop("http://".length)
    else -> this
}

/** Reads and validates the shipped preset data file. Only HTTPS catalogue and policy links ship. */
fun parseCataloguePresets(json: String): List<CataloguePreset> {
    val entries: JsonArray = Json.parseToJsonElement(json).jsonArray
    val presets = entries.map { element ->
        val entry: JsonObject = element.jsonObject
        fun required(key: String) = requireNotNull(entry[key]?.jsonPrimitive?.contentOrNull) { "Missing preset field: $key" }
        val address = required("address")
        val termsUrl = entry["termsUrl"]?.jsonPrimitive?.contentOrNull
        val searchTemplate = entry["searchTemplate"]?.jsonPrimitive?.contentOrNull
        require(searchTemplate == null || searchTemplate.startsWith("https://", ignoreCase = true)) { "Preset search addresses must use HTTPS" }
        require(address.startsWith("https://", ignoreCase = true)) { "Preset addresses must use HTTPS" }
        require(termsUrl == null || termsUrl.startsWith("https://", ignoreCase = true)) { "Preset links must use HTTPS" }
        CataloguePreset(
            id = required("id"),
            name = required("name"),
            address = address,
            description = required("description"),
            shortDescription = required("shortDescription"),
            accountLabel = required("accountLabel"),
            needsAccount = requireNotNull(entry["needsAccount"]?.jsonPrimitive?.boolean) { "Missing preset field: needsAccount" },
            termsUrl = termsUrl,
            listEntriesAreBooks = entry["listEntriesAreBooks"]?.jsonPrimitive?.boolean ?: false,
            searchTemplate = searchTemplate,
        )
    }
    require(presets.map { it.id }.distinct().size == presets.size) { "Preset ids must be unique" }
    require(presets.map { it.address }.distinct().size == presets.size) { "Preset addresses must be unique" }
    return presets
}

/** Preset id to the id of the catalogue already added at its address. */
fun addedCataloguePresets(presets: List<CataloguePreset>, catalogueIdsByAddress: Map<String, String>): Map<String, String> =
    presets.mapNotNull { preset -> catalogueIdsByAddress.entries.firstOrNull { preset.matchesAddress(it.key) }?.let { preset.id to it.value } }.toMap()
