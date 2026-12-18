package com.retro99.analytics.implementation

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.AppleSearchAdsAttribution
import com.retro99.analytics.api.InstallAttribution
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InstallAttributionTest {
    private fun parse(referrer: String?) = InstallAttribution.parse(referrer, "play")

    @Test
    fun `an organic Play referrer gives source and medium`() {
        val a = parse("utm_source=google-play&utm_medium=organic")
        assertEquals("google-play", a.utmSource)
        assertEquals("organic", a.utmMedium)
        assertNull(a.utmCampaign)
        assertEquals(
            mapOf("install_utm_source" to "google-play", "install_utm_medium" to "organic", "install_source" to "play"),
            a.toProperties(),
        )
    }

    @Test
    fun `a campaign link keeps all three`() {
        val a = parse("utm_source=newsletter&utm_medium=email&utm_campaign=launch_2026")
        assertEquals(Triple("newsletter", "email", "launch_2026"), Triple(a.utmSource, a.utmMedium, a.utmCampaign))
    }

    @Test
    fun `values are url decoded trimmed and lowercased`() {
        val a = parse("utm_source=%20Reddit%20&utm_medium=Social%2Bpost&utm_campaign=Read+Aloud%21")
        assertEquals("reddit", a.utmSource)
        assertEquals("socialpost", a.utmMedium)
        assertEquals("readaloud", a.utmCampaign)
        assertEquals("caf", parse("utm_source=caf%C3%A9").utmSource)
        assertEquals("azzb", parse("utm_source=a%zzb").utmSource)
    }

    @Test
    fun `junk is stripped and oversized values are cut`() {
        val a = parse("utm_source=%3Cscript%3Ealert(1)%3C%2Fscript%3E&utm_medium=%25%25&utm_campaign=" + "a".repeat(200))
        assertEquals("scriptalert1script", a.utmSource)
        assertNull(a.utmMedium) // nothing safe left: dropped
        assertEquals(64, a.utmCampaign?.length)
    }

    @Test
    fun `other keys and the raw string never leave`() {
        val a = parse("anid=admob&utm_source=g&mc_cid=zzz&referrer=raw&gad_source=1")
        assertEquals(mapOf("install_utm_source" to "g", "install_source" to "play"), a.toProperties())
    }

    @Test
    fun `term content and the three click ids are read`() {
        val a = parse("utm_source=google&utm_medium=cpc&utm_term=Read+Aloud&utm_content=Ad1&gclid=Cj0KCQiA-x_Y9z&gbraid=0AAAAA_b-c&wbraid=Wb9")
        assertEquals("readaloud", a.utmTerm) // the plus is a space, which is then cut
        assertEquals("Ad1", a.utmContent) // utm_content keeps its case
        assertEquals("Cj0KCQiA-x_Y9z", a.clickIds["install_gclid"]) // mixed case kept
        assertEquals("0AAAAA_b-c", a.clickIds["install_gbraid"])
        assertEquals("Wb9", a.clickIds["install_wbraid"])
        assertEquals("Cj0KCQiA-x_Y9z", a.toProperties()["install_gclid"])
    }

    @Test
    fun `facebook and tiktok click ids keep their case`() {
        val a = parse("fbclid=IwAR0_Ab-c.D&ttclid=E.C.P.AbC_9")
        assertEquals("IwAR0_Ab-c.D", a.clickIds["install_fbclid"])
        assertEquals("E.C.P.AbC_9", a.clickIds["install_ttclid"])
        assertEquals("E.C.P.AbC_9", a.toProperties()["install_ttclid"])
        assertNull(parse("fbclid=%3C%3E").clickIds["install_fbclid"])
    }

    @Test
    fun `snapchat ScCid matches in any key case and keeps the value case`() {
        assertEquals("Ab1_c-D.9", parse("ScCid=Ab1_c-D.9").clickIds["install_sccid"])
        assertEquals("Ab1", parse("sccid=Ab1").clickIds["install_sccid"])
        assertEquals("Ab1", parse("SCCID=Ab1").clickIds["install_sccid"])
        assertEquals("Ab1_c-D.9", parse("ScCid=Ab1_c-D.9").toProperties()["install_sccid"])
        assertNull(parse("ScCid=%3C%3E").clickIds["install_sccid"])
    }

    @Test
    fun `reddit rdt_cid keeps its case`() {
        val a = parse("utm_source=reddit&rdt_cid=Xy_12-ab.C")
        assertEquals("Xy_12-ab.C", a.clickIds["install_rdt_cid"])
        assertEquals("Xy_12-ab.C", a.toProperties()["install_rdt_cid"])
    }

    @Test
    fun `a Meta app install utm_content blob is kept as it is`() {
        val json = """{"app":123,"t":1700000000,"source":{"data":"AbCd+/=eyJ4IjoxfQ","nonce":"a1B2"}}"""
        val encoded = json.replace("{", "%7B").replace("}", "%7D").replace("\"", "%22").replace(":", "%3A").replace(",", "%2C")
            .replace("/", "%2F").replace("=", "%3D").replace("+", "%2B")
        val a = parse("utm_source=apps.facebook.com&utm_content=$encoded%00%0A")
        assertEquals(json, a.utmContent)
        assertEquals("apps.facebook.com", a.utmSource)
        assertEquals(1024, parse("utm_content=" + "Ab".repeat(1000)).utmContent?.length)
    }

    @Test
    fun `a click id is capped at 256 and cleaned of illegal characters`() {
        assertEquals(256, parse("gclid=" + "Ab1".repeat(200)).clickIds["install_gclid"]?.length)
        assertEquals("Cj0KCQbiAxY", parse("gclid=Cj0KCQ%3Cb%3EiA%20x%27Y%22").clickIds["install_gclid"])
        assertNull(parse("gclid=%3C%3E%20").clickIds["install_gclid"])
        assertNull(parse("gclid=").clickIds["install_gclid"])
    }

    @Test
    fun `empty null and keyless input give only the installer`() {
        for (input in listOf(null, "", "&&", "utm_source", "utm_source=", "utm_source=%20")) {
            assertEquals(mapOf("install_source" to "play"), parse(input).toProperties(), "input $input")
        }
    }

    @Test
    fun `every network in the click id list is read in any key case and keeps the value case`() {
        assertEquals(13, InstallAttribution.CLICK_IDS.size)
        for ((key, property) in InstallAttribution.CLICK_IDS) {
            assertEquals("Ab1_c-D.9", parse("$key=Ab1_c-D.9").toProperties()[property], key)
            assertEquals("Ab1_c-D.9", parse("${key.uppercase()}=Ab1_c-D.9").toProperties()[property], key)
            assertNull(parse("$key=%3C%3E").toProperties()[property], key)
            assertEquals(256, parse("$key=" + "Ab1".repeat(200)).toProperties()[property]?.length, key)
        }
        assertEquals(InstallAttribution.CLICK_IDS.size, InstallAttribution.CLICK_IDS.map { it.second }.toSet().size)
        assertEquals("Q9", parse("qclid=Q9").clickIds["install_qclid"])
        assertEquals("maas_adg_Ab1", parse("maas=maas_adg_Ab1").clickIds["install_amazon_maas"])
    }

    @Test
    fun `the installer is a fixed word`() {
        assertEquals("galaxy_store", InstallAttribution.installerWord("com.sec.android.app.samsungapps"))
        assertEquals("appgallery", InstallAttribution.installerWord("com.huawei.appmarket"))
        assertEquals("play", InstallAttribution.installerWord("com.android.vending"))
        assertEquals("sideload", InstallAttribution.installerWord(null))
        assertEquals("sideload", InstallAttribution.installerWord("com.android.shell"))
        assertEquals("other", InstallAttribution.installerWord("com.amazon.venezia"))
    }

    @Test
    fun `apple search ads attribution true gives the asa fields and apple_search_ads`() {
        val a = AppleSearchAdsAttribution.toInstallAttribution(
            """{"attribution":true,"orgId":40669820,"campaignId":542370539,"conversionType":"Download","clickDate":"2026-11-28T10:11Z","adGroupId":542317095,"countryOrRegion":"US","keywordId":87675432,"adId":542317136,"extra":"x"}""",
        )
        assertEquals("apple_search_ads", a.installSource)
        assertEquals(
            mapOf(
                "install_asa_org_id" to "40669820", "install_asa_campaign_id" to "542370539", "install_asa_ad_group_id" to "542317095",
                "install_asa_keyword_id" to "87675432", "install_asa_ad_id" to "542317136", "install_asa_conversion_type" to "Download",
                "install_asa_country_or_region" to "US", "install_asa_click_date" to "2026-11-28T10:11Z", "install_source" to "apple_search_ads",
            ),
            a.toProperties(),
        )
    }

    @Test
    fun `apple search ads with no attribution junk or no answer is app_store with nothing else`() {
        for (json in listOf("""{"attribution":false}""", """{"attribution":false,"orgId":1}""", "not json", "[]", "", null, """{"orgId":1}""")) {
            assertEquals(mapOf("install_source" to "app_store"), AppleSearchAdsAttribution.toInstallAttribution(json).toProperties(), "json $json")
        }
        val partial = AppleSearchAdsAttribution.toInstallAttribution("""{"attribution":true,"campaignId":"<b>7</b>"}""")
        assertEquals(mapOf("install_asa_campaign_id" to "b7b", "install_source" to "apple_search_ads"), partial.toProperties())
    }

    @Test
    fun `the reader is picked by installer and a store without one has no referrer`() {
        fun reading(text: String) = InstallReferrerSource { it(ReferrerResult.Found(text)) }
        val readers = mapOf("play" to reading("p"), "appgallery" to reading("h"))
        fun answer(installer: String): ReferrerResult? {
            var result: ReferrerResult? = null
            pickReferrerSource(installer, readers).read { result = it }
            return result
        }
        assertEquals(ReferrerResult.Found("p"), answer("play"))
        assertEquals(ReferrerResult.Found("h"), answer("appgallery"))
        for (other in listOf("sideload", "other", "galaxy_store", "")) assertEquals(ReferrerResult.NotSupported, answer(other), other)
    }

    private class Recorder(var accepting: Boolean = true) : Analytics {
        val sent = mutableListOf<InstallAttribution>()
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
        override fun setInstallAttribution(attribution: InstallAttribution): Boolean {
            if (accepting) sent += attribution
            return accepting
        }
    }

    /** Stands in for [PostHogClient.whenCollecting]: [turnOn] is "usage sharing was applied as on". */
    private class Sharing {
        private val listeners = mutableListOf<() -> Unit>()
        val register: (() -> Unit) -> Unit = { listeners += it }
        fun turnOn() = listeners.toList().forEach { it() }
    }

    private fun reporter(prefs: InMemoryPreferences, analytics: Recorder, result: ReferrerResult, sharing: Sharing = Sharing()) =
        InstallAttributionReporter(prefs, analytics, { it(result) }, sharing.register) { InstallAttribution.parse(it, "play") }

    @Test
    fun `the first run sends and the second does not`() {
        val prefs = InMemoryPreferences()
        val analytics = Recorder()
        reporter(prefs, analytics, ReferrerResult.Found("utm_source=g")).reportOnce()
        reporter(prefs, analytics, ReferrerResult.Found("utm_source=g")).reportOnce()
        assertEquals(listOf<String?>("g"), analytics.sent.map { it.utmSource })
    }

    @Test
    fun `an unavailable service retries and a missing feature does not`() {
        val prefs = InMemoryPreferences()
        val analytics = Recorder()
        reporter(prefs, analytics, ReferrerResult.Unavailable).reportOnce()
        assertEquals(0, analytics.sent.size)
        assertEquals(false, prefs.getBoolean(PreferencesKey.InstallAttributionDone))
        reporter(prefs, analytics, ReferrerResult.NotSupported).reportOnce()
        reporter(prefs, analytics, ReferrerResult.Unavailable).reportOnce()
        assertEquals(1, analytics.sent.size)
        assertNull(analytics.sent.single().utmSource)
    }

    @Test
    fun `a second callback from one read does not send again`() {
        val prefs = InMemoryPreferences()
        val analytics = Recorder()
        InstallAttributionReporter(prefs, analytics, { it(ReferrerResult.Found(null)); it(ReferrerResult.Found(null)) }, Sharing().register) {
            InstallAttribution.parse(it, "play")
        }.reportOnce()
        assertEquals(1, analytics.sent.size)
    }

    @Test
    fun `with sharing off nothing is marked done and it is sent when sharing turns on`() {
        val prefs = InMemoryPreferences()
        val analytics = Recorder(accepting = false)
        val sharing = Sharing()
        reporter(prefs, analytics, ReferrerResult.Found("utm_source=g"), sharing).reportOnce()
        assertEquals(0, analytics.sent.size)
        assertEquals(false, prefs.getBoolean(PreferencesKey.InstallAttributionDone))
        analytics.accepting = true
        sharing.turnOn()
        sharing.turnOn()
        assertEquals(listOf<String?>("g"), analytics.sent.map { it.utmSource })
        assertEquals(true, prefs.getBoolean(PreferencesKey.InstallAttributionDone))
    }

    @Test
    fun `an answer that arrives before sharing is applied waits for it`() {
        val prefs = InMemoryPreferences()
        val analytics = Recorder(accepting = false)
        val sharing = Sharing()
        var answer: ((ReferrerResult) -> Unit)? = null
        InstallAttributionReporter(prefs, analytics, { answer = it }, sharing.register) { InstallAttribution.parse(it, "play") }.reportOnce()
        sharing.turnOn() // applied as on, but still nothing to send
        analytics.accepting = false
        answer!!(ReferrerResult.Found("utm_source=g")) // the answer lands while sharing is not applied
        assertEquals(0, analytics.sent.size)
        analytics.accepting = true
        sharing.turnOn()
        assertEquals(1, analytics.sent.size)
    }

    @Test
    fun `a busy service and then a real answer in the same launch still sends`() {
        val prefs = InMemoryPreferences()
        val analytics = Recorder()
        InstallAttributionReporter(
            prefs, analytics, { it(ReferrerResult.Unavailable); it(ReferrerResult.Found("utm_source=g")) }, Sharing().register,
        ) { InstallAttribution.parse(it, "play") }.reportOnce()
        assertEquals(listOf<String?>("g"), analytics.sent.map { it.utmSource })
    }

    @Test
    fun `Firebase user properties are few with names of 24 characters or less`() {
        assertEquals(true, InstallAttribution.FIREBASE_USER_PROPERTIES.size <= 6)
        for (name in InstallAttribution.FIREBASE_USER_PROPERTIES) assertEquals(true, name.length <= 24, name)
        val full = InstallAttribution(
            utmSource = "s", utmMedium = "m", utmCampaign = "c", utmTerm = "t", utmContent = "x",
            clickIds = mapOf("install_gclid" to "g"),
            extras = AppleSearchAdsAttribution.toInstallAttribution(
                """{"attribution":true,"orgId":1,"campaignId":2,"conversionType":"Download","countryOrRegion":"SI","clickDate":"2026-11-28T10:00Z"}""",
            ).extras,
            installSource = "apple_search_ads",
        )
        val user = full.firebaseUserProperties()
        assertEquals(true, user.keys.all { it.length <= 24 })
        assertEquals(setOf("install_source", "install_utm_source", "install_utm_medium", "install_utm_campaign", "install_asa_campaign_id"), user.keys)
        // Event parameter names may be 40 characters: every name we send fits.
        assertEquals(true, full.firebaseEventParameters().keys.all { it.length <= 40 })
        assertEquals(full.toProperties().keys, full.firebaseEventParameters().keys)
    }

    @Test
    fun `a long value is left out of Firebase and kept whole for PostHog`() {
        val a = InstallAttribution(utmSource = "s".repeat(40), utmContent = "c".repeat(300), installSource = "play")
        assertEquals(setOf("install_source"), a.firebaseUserProperties().keys)
        assertEquals(setOf("install_utm_source", "install_source"), a.firebaseEventParameters().keys)
        assertEquals(300, a.toProperties().getValue("install_utm_content").length)
    }
}
