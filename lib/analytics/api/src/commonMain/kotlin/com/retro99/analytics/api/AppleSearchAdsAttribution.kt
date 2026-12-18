package com.retro99.analytics.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Apple Search Ads attribution (AdServices) for iPhone: the JSON answer of `api-adservices.apple.com/api/v1/`
 * reduced to a fixed set of fields, each cleaned to `[A-Za-z0-9._:-]` and 64 characters.
 */
object AppleSearchAdsAttribution {
    /** Apple's field to the property it is sent as. */
    val FIELDS: List<Pair<String, String>> = listOf(
        "orgId" to "install_asa_org_id",
        "campaignId" to "install_asa_campaign_id",
        "adGroupId" to "install_asa_ad_group_id",
        "keywordId" to "install_asa_keyword_id",
        "adId" to "install_asa_ad_id",
        "conversionType" to "install_asa_conversion_type",
        "countryOrRegion" to "install_asa_country_or_region",
        "clickDate" to "install_asa_click_date",
    )

    /**
     * [json] is Apple's answer, or null when there is none (no token, an error, no answer): the install is then
     * `app_store`. `attribution: true` makes it `apple_search_ads` with the fields that are present; anything
     * else, including text that is not a JSON object, is `app_store` with no fields.
     */
    fun toInstallAttribution(json: String?): InstallAttribution {
        val obj = runCatching { json?.let { Json.parseToJsonElement(it) } as? JsonObject }.getOrNull()
        val attributed = (obj?.get("attribution") as? JsonPrimitive)?.booleanOrNull == true
        if (obj == null || !attributed) return InstallAttribution(installSource = "app_store")
        val extras = buildMap {
            for ((field, property) in FIELDS) {
                val value = (obj[field] as? JsonPrimitive)?.content?.trim()
                    ?.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._:-" }?.take(64)
                if (!value.isNullOrEmpty()) put(property, value)
            }
        }
        return InstallAttribution(extras = extras, installSource = "apple_search_ads")
    }
}
