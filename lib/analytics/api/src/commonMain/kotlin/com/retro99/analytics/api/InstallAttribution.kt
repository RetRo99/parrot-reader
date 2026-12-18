package com.retro99.analytics.api

/**
 * Where this install came from, sent once per install (PostHog `$set_once` person properties and the
 * `install_attributed` event). Only the campaign fields below and one fixed installer word ever leave the
 * device: build it with [parse] (or [AppleSearchAdsAttribution]), never from raw link text.
 */
data class InstallAttribution(
    val utmSource: String? = null,
    val utmMedium: String? = null,
    val utmCampaign: String? = null,
    val utmTerm: String? = null,
    val utmContent: String? = null,
    /** Ad click IDs by property name (see [CLICK_IDS]), value case kept. */
    val clickIds: Map<String, String> = emptyMap(),
    /** Further cleaned properties, such as the `install_asa_*` ones from Apple Search Ads. */
    val extras: Map<String, String> = emptyMap(),
    /** `play`, `galaxy_store`, `appgallery`, `sideload`, `other` (Android) or `app_store`, `apple_search_ads` (iPhone). */
    val installSource: String,
) {
    /** The properties as the tracking plan names them; a missing campaign field is left out. */
    fun toProperties(): Map<String, String> = buildMap {
        utmSource?.let { put(UTM_SOURCE, it) }
        utmMedium?.let { put(UTM_MEDIUM, it) }
        utmCampaign?.let { put(UTM_CAMPAIGN, it) }
        utmTerm?.let { put(UTM_TERM, it) }
        utmContent?.let { put(UTM_CONTENT, it) }
        putAll(clickIds)
        putAll(extras)
        put(INSTALL_SOURCE, installSource)
    }

    /** What Firebase takes as user properties: the short list, values within its limit (a longer one is left out, never cut). */
    fun firebaseUserProperties(): Map<String, String> =
        toProperties().filter { (name, value) -> name in FIREBASE_USER_PROPERTIES && value.length <= FIREBASE_USER_VALUE_MAX }

    /** What Firebase takes as event parameters: values up to 100 characters (a click ID that is longer is left out, never cut). */
    fun firebaseEventParameters(): Map<String, String> = toProperties().filterValues { it.length <= FIREBASE_PARAM_VALUE_MAX }

    companion object {
        const val UTM_SOURCE = "install_utm_source"
        const val UTM_MEDIUM = "install_utm_medium"
        const val UTM_CAMPAIGN = "install_utm_campaign"
        const val UTM_TERM = "install_utm_term"
        const val UTM_CONTENT = "install_utm_content"
        const val INSTALL_SOURCE = "install_source"
        const val EVENT_NAME = "install_attributed"

        /**
         * Every ad network click ID the install referrer may carry: referrer key to property name. The keys are
         * matched in any case. One line per network: the parser, the tests and the tracking plan's list follow this.
         */
        val CLICK_IDS: List<Pair<String, String>> = listOf(
            "gclid" to "install_gclid", // Google
            "gbraid" to "install_gbraid", // Google (iOS web to app)
            "wbraid" to "install_wbraid", // Google (web to iOS app)
            "fbclid" to "install_fbclid", // Meta
            "ttclid" to "install_ttclid", // TikTok
            "sccid" to "install_sccid", // Snapchat (written ScCid)
            "rdt_cid" to "install_rdt_cid", // Reddit
            "msclkid" to "install_msclkid", // Microsoft
            "li_fat_id" to "install_li_fat_id", // LinkedIn
            "twclid" to "install_twclid", // X
            "epik" to "install_epik", // Pinterest
            "qclid" to "install_qclid", // Quora
            // Amazon Attribution tags carry maas=maas_adg_..., per third-party guides; Amazon's own reference was not
            // readable (2026-11-28), so this one is unverified.
            "maas" to "install_amazon_maas",
        )

        /**
         * The only properties Firebase gets as user properties (it allows 25 in all, names up to 24 characters, values
         * up to 36). The rest, with longer names or values, go to PostHog and to the Firebase event only.
         */
        val FIREBASE_USER_PROPERTIES: Set<String> =
            setOf(INSTALL_SOURCE, UTM_SOURCE, UTM_MEDIUM, UTM_CAMPAIGN, "install_asa_campaign_id")

        private const val FIREBASE_USER_VALUE_MAX = 36
        private const val FIREBASE_PARAM_VALUE_MAX = 100
        private const val MAX_LENGTH = 64
        private const val MAX_CLICK_ID_LENGTH = 256
        private const val MAX_UTM_CONTENT_LENGTH = 1024

        /**
         * [referrer] is the install referrer string (`utm_source=google-play&utm_medium=organic`), untrusted link
         * text: only `utm_source`, `utm_medium`, `utm_campaign`, `utm_term` (URL-decoded, trimmed, lowercased,
         * `[a-z0-9._-]`, 64 characters) and the [CLICK_IDS] (URL-decoded, case kept, `[A-Za-z0-9._-]`, 256
         * characters) are read; empty ones are dropped. `utm_content` is the exception: Meta app-install ads put an
         * encrypted JSON blob there, so it is kept as it is, minus control characters, up to 1024 characters.
         * Every other key is ignored and the raw string is never kept.
         */
        fun parse(referrer: String?, installSource: String): InstallAttribution {
            val pairs = referrer.orEmpty().split('&').filter { it.contains('=') }
                .associate { it.substringBefore('=') to percentDecode(it.substringAfter('=')) } // a repeated key keeps its last value
            fun utm(key: String) = pairs[key]?.let(::cleanUtm)?.ifEmpty { null }
            val clickIds = buildMap {
                for ((key, property) in CLICK_IDS) {
                    pairs.entries.lastOrNull { it.key.equals(key, ignoreCase = true) }?.value
                        ?.let(::cleanClickId)?.ifEmpty { null }?.let { put(property, it) }
                }
            }
            return InstallAttribution(
                utmSource = utm("utm_source"),
                utmMedium = utm("utm_medium"),
                utmCampaign = utm("utm_campaign"),
                utmTerm = utm("utm_term"),
                utmContent = pairs["utm_content"]?.let(::cleanContent)?.ifEmpty { null },
                clickIds = clickIds,
                installSource = installSource,
            )
        }

        /** Package name of the installing app to one fixed word: `play`, `galaxy_store`, `appgallery`, `sideload` (adb, none) or `other`. */
        fun installerWord(installerPackage: String?): String = when (installerPackage) {
            "com.android.vending" -> "play"
            "com.sec.android.app.samsungapps" -> "galaxy_store"
            "com.huawei.appmarket" -> "appgallery"
            null, "", "com.google.android.packageinstaller", "com.android.shell", "com.android.packageinstaller" -> "sideload"
            else -> "other"
        }

        private fun cleanUtm(decoded: String): String =
            decoded.trim().lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }
                .take(MAX_LENGTH)

        private fun cleanContent(decoded: String): String =
            decoded.trim().filter { !it.isISOControl() }.take(MAX_UTM_CONTENT_LENGTH)

        private fun cleanClickId(decoded: String): String =
            decoded.trim().filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }
                .take(MAX_CLICK_ID_LENGTH)

        /** `+` is a space and `%XX` a UTF-8 byte; a bad escape is kept as text (it is filtered away later). */
        private fun percentDecode(text: String): String {
            val bytes = ArrayList<Byte>(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val hex = if (c == '%' && i + 3 <= text.length) text.substring(i + 1, i + 3) else null
                when {
                    c == '+' -> bytes.add(' '.code.toByte())
                    hex != null && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } -> {
                        bytes.add(hex.toInt(16).toByte())
                        i += 2
                    }
                    else -> bytes.addAll(c.toString().encodeToByteArray().toList())
                }
                i++
            }
            return bytes.toByteArray().decodeToString()
        }
    }
}
