package com.retro99.server.parrotcloud.prefs

import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What [AppPreferenceSyncPolicy.snapshot] returns (the behaviour, not a list of names) for one stored key of every
 * [PreferencesKey] class. A class syncs only when [AppPreferenceSyncPolicy.treatment] says Synced; no secret or
 * credential class ever shows up. This runs on every target (no reflection); that the table below names every real
 * class is checked by `PreferencesKeyClassificationTest` in androidHostTest, the only place that can list classes.
 */
class PreferencesKeySnapshotTest {
    private val secret = "secret-xyz-7"
    private val profile = "p1"
    private val cloudBook = "cloud-book-1"

    private class Local(val cls: String, val key: PreferencesKey)

    /** One stored key per Local class. */
    private val locals: List<Local> = listOf(
        "AnalyticsFirstLaunch" to PreferencesKey.AnalyticsFirstLaunch,
        "AnalyticsActivated" to PreferencesKey.AnalyticsActivated,
        "AnalyticsBookCompleted" to PreferencesKey.AnalyticsBookCompleted(profile, "b"),
        "PostHogIdentifiedUser" to PreferencesKey.PostHogIdentifiedUser,
        "InstallAttributionDone" to PreferencesKey.InstallAttributionDone,
        "InstallationDeviceId" to PreferencesKey.InstallationDeviceId,
        "UsageDataSharing" to PreferencesKey.UsageDataSharing,
        "UsageDataSharingAnswered" to PreferencesKey.UsageDataSharingAnswered,
        "AppPreferenceSyncStarted" to PreferencesKey.AppPreferenceSyncStarted(profile, "acct"),
        "AppPreferenceSyncProvenance" to PreferencesKey.AppPreferenceSyncProvenance,
        "ReaderSettings" to PreferencesKey.ReaderSettings,
        "AudioLastPause" to PreferencesKey.AudioLastPause,
        "CarLastSelection" to PreferencesKey.CarLastSelection(profile),
        "CurrentlyReading" to PreferencesKey.CurrentlyReading,
        "CurrentlyReadingCleared" to PreferencesKey.CurrentlyReadingCleared,
        "OpenReadingSession" to PreferencesKey.OpenReadingSession,
        "FurthestReadPosition" to PreferencesKey.FurthestReadPosition("s", "b"),
        "PositionChoice" to PreferencesKey.PositionChoice("s", "b"),
        "PositionChoiceIndex" to PreferencesKey.PositionChoiceIndex,
        "PreviouslyOffered" to PreferencesKey.PreviouslyOffered("s", "b"),
        "NarrationAudioFile" to PreferencesKey.NarrationAudioFile("s", "b"),
        "ReadAloudSentencePlace" to PreferencesKey.ReadAloudSentencePlace("s", "b"),
        "ReadAloudSentencePlaceBooks" to PreferencesKey.ReadAloudSentencePlaceBooks("s"),
        "AudiobookChapters" to PreferencesKey.AudiobookChapters("s", "b"),
        "RecentLibrarySearches" to PreferencesKey.RecentLibrarySearches,
        "RecentBookSearches" to PreferencesKey.RecentBookSearches("s", "b"),
        "PronunciationSeries" to PreferencesKey.PronunciationSeries("b"),
        "ReaderCustomFonts" to PreferencesKey.ReaderCustomFonts,
        "BookLanguageTarget" to PreferencesKey.BookLanguageTarget("b"),
        "DatabaseSchemaVersion" to PreferencesKey.DatabaseSchemaVersion,
        "FileLoggingEnabled" to PreferencesKey.FileLoggingEnabled,
        "FileLoggingCrashesOnly" to PreferencesKey.FileLoggingCrashesOnly,
        "PendingBookSettingsMoves" to PreferencesKey.PendingBookSettingsMoves,
        "BubblePosition" to PreferencesKey.BubblePosition,
        "ReaderControlsHintSeen" to PreferencesKey.ReaderControlsHintSeen,
        "ReaderPanelPinned" to PreferencesKey.ReaderPanelPinned,
        "LibraryFilterColumnHidden" to PreferencesKey.LibraryFilterColumnHidden,
        "LastHomeTab" to PreferencesKey.LastHomeTab,
        "LastHomeTabLeftAt" to PreferencesKey.LastHomeTabLeftAt,
        "LastSupertonicVoice" to PreferencesKey.LastSupertonicVoice,
        "TranslateNoticeAccepted" to PreferencesKey.TranslateNoticeAccepted,
        "ReadwiseNoticeAccepted" to PreferencesKey.ReadwiseNoticeAccepted,
        "OnboardingState" to PreferencesKey.OnboardingState,
        "FirstTimeGuide" to PreferencesKey.FirstTimeGuide,
        "HardcoverPush" to PreferencesKey.HardcoverPush("s"),
        "VoiceOfferAnswered" to PreferencesKey.VoiceOfferAnswered("sl"),
        "PreparedAudioDropboxSend" to PreferencesKey.PreparedAudioDropboxSend,
        "PreparedAudioDropboxMobileData" to PreferencesKey.PreparedAudioDropboxMobileData,
        "PreparedAudioDropboxSignIns" to PreferencesKey.PreparedAudioDropboxSignIns,
        "PreparedAudioDropboxOfferDismissed" to PreferencesKey.PreparedAudioDropboxOfferDismissed,
        "RegisteredServers" to PreferencesKey.RegisteredServers,
        "CatalogueSources" to PreferencesKey.CatalogueSources,
        "CatalogueAccessStatus" to PreferencesKey.CatalogueAccessStatus,
        "CatalogueAccessGenerations" to PreferencesKey.CatalogueAccessGenerations,
        "SkippedLogin" to PreferencesKey.SkippedLogin,
        "SyncDestinationIssues" to PreferencesKey.SyncDestinationIssues,
        "SyncDailyTotals" to PreferencesKey.SyncDailyTotals,
        "DeclinedSendEdits" to PreferencesKey.DeclinedSendEdits,
        "DismissedLinkedResume" to PreferencesKey.DismissedLinkedResume,
        "OpdsCredentials" to PreferencesKey.OpdsCredentials,
        "ServerCredentials" to PreferencesKey.ServerCredentials,
        "AskService" to PreferencesKey.AskService,
        "SpeechEndpoint" to PreferencesKey.SpeechEndpoint,
        "CloudSession" to PreferencesKey.CloudSession(profile, "acct"),
        "CloudSessionAccount" to PreferencesKey.CloudSessionAccount(profile),
        "CloudReauthenticationAccount" to PreferencesKey.CloudReauthenticationAccount(profile),
        "PendingCloudAuthentication" to PreferencesKey.PendingCloudAuthentication(profile),
        "PendingCloudTermsAcceptance" to PreferencesKey.PendingCloudTermsAcceptance(profile),
        "SyncCursor" to PreferencesKey.SyncCursor(profile, "acct"),
        "CloudRecapsEnabled" to PreferencesKey.CloudRecapsEnabled,
        "CloudStoredRecapsEnabled" to PreferencesKey.CloudStoredRecapsEnabled,
        "CloudRecapConsentAccount" to PreferencesKey.CloudRecapConsentAccount,
        "RecapAllowedAccount" to PreferencesKey.RecapAllowedAccount,
        "DismissedRecapBanners" to PreferencesKey.DismissedRecapBanners,
        "StarterLibraryProgress" to PreferencesKey.StarterLibraryProgress,
        "UserProfiles" to PreferencesKey.UserProfiles,
        "ActiveProfileId" to PreferencesKey.ActiveProfileId,
        "ProfileMigrationVersion" to PreferencesKey.ProfileMigrationVersion,
        "CloudProfileLinks" to PreferencesKey.CloudProfileLinks,
        // The generic carriers: classified by the name they carry, so a secret carried by one stays out too.
        "UserScoped" to PreferencesKey.UserScoped(profile, "OpdsCredentials"),
        "Named" to PreferencesKey.Named("ServerCredentials"),
    ).map { Local(it.first, it.second) }

    /** One stored key per Synced class, how to give it a value, and the portable name that must come out. */
    private class Synced(val cls: String, val name: String, val write: Preferences.() -> Unit)

    private fun named(raw: String) = PreferencesKey.Named(raw)
    private fun text(cls: String, key: PreferencesKey, name: String = cls) =
        Synced(cls, name) { putString(key, "v") }
    private fun bool(cls: String, key: PreferencesKey) = Synced(cls, cls) { putBoolean(key, true) }

    private val synced: List<Synced> = listOf(
        text("ThemeMode", PreferencesKey.ThemeMode),
        bool("AudioSkipSilence", PreferencesKey.AudioSkipSilence),
        Synced("AudioVolumeBoostDb", "AudioVolumeBoostDb") { putLong(PreferencesKey.AudioVolumeBoostDb, 4) },
        bool("AudioSmartRewind", PreferencesKey.AudioSmartRewind),
        Synced("SleepTimerCustomMinutes", "SleepTimerCustomMinutes") { putLong(PreferencesKey.SleepTimerCustomMinutes, 9) },
        bool("SleepTimerFadeOut", PreferencesKey.SleepTimerFadeOut),
        text("LookupChoice", PreferencesKey.LookupChoice),
        text("SelectionMenuShortcuts", PreferencesKey.SelectionMenuShortcuts),
        text("SelectionMenuOpening", PreferencesKey.SelectionMenuOpening),
        text("SelectionMenuPreview", PreferencesKey.SelectionMenuPreview),
        text("SelectionMenuXRay", PreferencesKey.SelectionMenuXRay),
        text("WebTranslator", PreferencesKey.WebTranslator),
        bool("TranslateEnabled", PreferencesKey.TranslateEnabled),
        text("LanguageTarget", PreferencesKey.LanguageTarget),
        text("QuoteCardStyle", PreferencesKey.QuoteCardStyle),
        text("QuoteCardFormat", PreferencesKey.QuoteCardFormat),
        text("HighlightExportFormat", PreferencesKey.HighlightExportFormat),
        bool("OpenLastBookOnLaunch", PreferencesKey.OpenLastBookOnLaunch),
        bool("ShowContinueReading", PreferencesKey.ShowContinueReading),
        bool("HardcoverEnabled", PreferencesKey.HardcoverEnabled),
        text("StatisticsRange", PreferencesKey.StatisticsRange),
        text("ReadLaterShelfId", PreferencesKey.ReadLaterShelfId),
        text("ComicReader", named("user_${profile}_ComicReader")),
        text("BookListFilterSort", named("user_${profile}_BookListFilterSort")),
        text("UpdateLinkedCopies", named("user_${profile}_UpdateLinkedCopies")),
        text("RecapPresentation", named("user_${profile}_RecapPresentation")),
        text("StarterLibraryOffered", named("user_${profile}_StarterLibraryOffered")),
        text("CloudBackupNoteDismissed", named("user_${profile}_CloudBackupNoteDismissed")),
        Synced("CastEnabled", "book:$cloudBook:CastEnabled") { putBoolean(PreferencesKey.CastEnabled(cloudBook), true) },
        Synced("HardcoverLink", "book:$cloudBook:HardcoverLink") { putString(PreferencesKey.HardcoverLink(cloudBook), """{"bookId":7}""") },
        Synced("BookLanguageMode", "book:$cloudBook:LanguageMode") { putString(PreferencesKey.BookLanguageMode(cloudBook), "sheet") },
        Synced("ComicRightToLeft", "book:$cloudBook:ComicRightToLeft") {
            putString(PreferencesKey.ComicRightToLeft(PARROT_CLOUD_SERVER_ID, cloudBook).let { named("user_${profile}_${it.name}") }, "true")
        },
        Synced("PronunciationRules", "pron:all\u001fhermione") {
            putString(PreferencesKey.PronunciationRules("all"), """[{"word":"Hermione","sounds":"her-MY-oh-nee"}]""")
        },
        Synced("AudiobookQueue", "queue:a") {
            putString(PreferencesKey.AudiobookQueue(profile), """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"a"}]""")
        },
    )

    private fun snapshotOf(write: Preferences.() -> Unit, treatment: Map<String, PrefTreatment> = AppPreferenceSyncPolicy.treatment): Map<String, String> {
        val prefs = InMemoryPreferences().apply(write)
        return AppPreferenceSyncPolicy.snapshot(prefs, profile, setOf(cloudBook), treatment)
    }

    @Test
    fun theTablesNameExactlyTheClassesOfTheClassificationMap() {
        val named = locals.map { it.cls } + synced.map { it.cls }
        assertEquals(named.size, named.toSet().size, "a class is listed twice")
        assertEquals(AppPreferenceSyncPolicy.treatment.keys, named.toSet())
        locals.forEach { assertTrue(AppPreferenceSyncPolicy.treatment[it.cls] is PrefTreatment.Local, it.cls) }
        synced.forEach { assertTrue(AppPreferenceSyncPolicy.treatment[it.cls] is PrefTreatment.Synced, it.cls) }
    }

    @Test
    fun aKeyOfALocalClassNeverAppearsInTheSnapshotWhateverItHolds() {
        for (local in locals) {
            listOf<Preferences.() -> Unit>(
                { putString(local.key, secret) },
                { putBoolean(local.key, true) },
                { putLong(local.key, 7) },
                { putString(local.key, """[{"word":"w","sounds":"$secret"}]""") },
                { putString(local.key, """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"$secret"}]""") },
            ).forEach { write ->
                val shot = snapshotOf(write)
                assertEquals(emptyMap(), shot, "${local.cls} (${local.key.name}) reached the snapshot")
            }
        }
    }

    @Test
    fun noSecretOrCredentialClassEverAppearsEvenWhenAllOfThemAreStoredTogether() {
        val secrets = listOf(
            "OpdsCredentials", "ServerCredentials", "AskService", "SpeechEndpoint", "CloudSession", "CloudSessionAccount",
            "CloudReauthenticationAccount", "PendingCloudAuthentication", "PendingCloudTermsAcceptance", "SyncCursor",
        )
        secrets.forEach { assertTrue(AppPreferenceSyncPolicy.treatment[it] is PrefTreatment.Local, it) }
        val shot = snapshotOf(write = {
            locals.filter { it.cls in secrets }.forEach { putString(it.key, secret) }
            // A profile-scoped copy of each, as the app stores some of them.
            secrets.forEach { putString(named("user_${profile}_$it"), secret) }
            putString(ThemeKey, "DARK")
        })
        assertEquals(mapOf("ThemeMode" to "DARK"), shot)
        assertFalse(shot.entries.any { secret in it.key || secret in it.value })
    }

    @Test
    fun aKeyOfASyncedClassComesOutUnderItsPortableName() {
        for (entry in synced) {
            val shot = snapshotOf(entry.write)
            assertTrue(entry.name in shot, "${entry.cls} should sync as ${entry.name}, got ${shot.keys}")
            // The queue also leaves as the whole-list row, for phones still on 1.0.2 (QA-BUG-0539).
            assertEquals(if (entry.cls == "AudiobookQueue") 2 else 1, shot.size, entry.cls)
        }
    }

    @Test
    fun aClassNotClassifiedSyncedCannotSyncWhateverElseIsTrue() {
        for (entry in synced) {
            val off = AppPreferenceSyncPolicy.treatment + (entry.cls to PrefTreatment.Local("test"))
            assertEquals(emptyMap(), snapshotOf(entry.write, off), entry.cls)
            // The same one source decides what a pulled row may write.
            assertFalse(AppPreferenceSyncPolicy.knows(entry.name, off), entry.cls)
        }
    }

    @Test
    fun aPerBookChoiceOfABookNotKnownAsAParrotCloudBookDoesNotSync() {
        val prefs = InMemoryPreferences().apply {
            putBoolean(PreferencesKey.CastEnabled("local-book"), true)
            putString(PreferencesKey.BookLanguageMode("local-book"), "sheet")
        }
        assertEquals(emptyMap(), AppPreferenceSyncPolicy.snapshot(prefs, profile, setOf(cloudBook)))
        assertEquals(emptyMap(), AppPreferenceSyncPolicy.snapshot(prefs, profile))
    }

    private companion object {
        val ThemeKey = PreferencesKey.ThemeMode
    }
}
