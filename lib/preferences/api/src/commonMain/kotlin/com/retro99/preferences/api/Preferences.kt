package com.retro99.preferences.api

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

interface Preferences {
    fun getStringOrNull(key: PreferencesKey): String?
    fun putString(key: PreferencesKey, value: String)

    /**
     * Like [putString], but returns only once the value is on storage, for a record a crash must not lose.
     * Android: SharedPreferences `commit()` (blocking, so call it off the main thread). iPhone: the Keychain-backed
     * write is synchronous, so plain [putString] already is durable. Web: localStorage writes are synchronous.
     * Both fall back to [putString] on purpose.
     */
    fun putStringDurably(key: PreferencesKey, value: String) = putString(key, value)
    fun observeStringOrNull(key: PreferencesKey): Flow<String?>
    fun getBoolean(key: PreferencesKey, defaultValue: Boolean = false): Boolean
    fun putBoolean(key: PreferencesKey, value: Boolean)
    fun observeBoolean(key: PreferencesKey, defaultValue: Boolean = false): Flow<Boolean>
    fun getLong(key: PreferencesKey, defaultValue: Long = 0L): Long
    fun putLong(key: PreferencesKey, value: Long)
    fun remove(key: PreferencesKey)

    /** Every stored key name (all profiles), so Parrot Cloud sync can find per-book and per-profile keys. */
    fun keyNames(): Set<String> = emptySet()

    /** The name of each key written or removed, as it happens (no replay), so a change can be noticed. */
    val changes: Flow<String> get() = emptyFlow()
}

/**
 * Json instance configured for preferences serialization.
 * - ignoreUnknownKeys: Allows adding new fields without breaking existing stored data
 * - coerceInputValues: Uses data class default values when JSON field is missing or null
 */
@PublishedApi
internal val preferencesJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

inline fun <reified T> Preferences.putObject(key: PreferencesKey, value: T) {
    putString(key, encodeStoredObject(value))
}

inline fun <reified T> encodeStoredObject(value: T): String = preferencesJson.encodeToString(value)

/** Save a draft spanning independent preference keys. A refused write restores the values this call changed. */
fun Preferences.putStringsOrRestore(values: Map<PreferencesKey, String>) {
    val undo = mutableListOf<() -> Unit>()
    try {
        for ((key, value) in values) {
            val before = getStringOrNull(key)
            if (value == before) continue
            putString(key, value)
            undo += {
                // A cloud pull or another editor may already have written a different value.
                if (getStringOrNull(key) == value) {
                    if (before == null) remove(key) else putString(key, before)
                }
            }
        }
    } catch (failure: Exception) {
        for (restore in undo.asReversed()) {
            try {
                restore()
            } catch (restoreFailure: Exception) {
                failure.addSuppressed(restoreFailure)
            }
        }
        throw failure
    }
}

private val selectionMenuShortcutsLock = SynchronizedObject()

/** Serializes editing the shortcut row with cloud writes to the same preference. */
fun <T> withSelectionMenuShortcutsLock(block: () -> T): T = synchronized(selectionMenuShortcutsLock, block)

/** Reads a stored string the way [getObject] does, for a caller that already holds the string. */
inline fun <reified T> decodeStoredObject(raw: String?): T? =
    raw?.let { runCatching { preferencesJson.decodeFromString<T>(it) }.getOrNull() }

inline fun <reified T> Preferences.getObject(key: PreferencesKey): T? {
    val jsonString = getStringOrNull(key) ?: return null
    return try {
        preferencesJson.decodeFromString<T>(jsonString)
    } catch (e: Exception) {
        // Note: This is in the API module without Analytics dependency.
        // Callers should handle null return appropriately.
        // Consider using a logged version in implementation if needed.
        null
    }
}

inline fun <reified T> Preferences.observeObject(key: PreferencesKey): Flow<T?> =
    observeStringOrNull(key).map { jsonString ->
        jsonString?.let {
            try {
                preferencesJson.decodeFromString<T>(it)
            } catch (e: Exception) {
                null
            }
        }
    }

sealed class PreferencesKey(val name: String) {
    data object AnalyticsFirstLaunch : PreferencesKey("AnalyticsFirstLaunch")
    /** Cast (a voice per character) is on for one book. */
    data class CastEnabled(val bookUuid: String) : PreferencesKey("CastEnabled:$bookUuid")
    data object AnalyticsActivated : PreferencesKey("AnalyticsActivated")
    /** Device-local deduplication only; neither profile nor book key is sent to analytics. */
    data class AnalyticsBookCompleted(val profileId: String, val localBookKey: String) :
        PreferencesKey("AnalyticsBookCompleted_${profileId}_$localBookKey")
    /** First-run onboarding state (JSON); this device only. */
    data object OnboardingState : PreferencesKey("OnboardingState")
    /** First-time guide (JSON: tips on, tips seen, event counters); this install only, never synced. */
    data object FirstTimeGuide : PreferencesKey("FirstTimeGuide")
    data object ReaderSettings : PreferencesKey("ReaderSettings")
    data object SleepTimerCustomMinutes : PreferencesKey("SleepTimerCustomMinutes")
    data object SleepTimerFadeOut : PreferencesKey("SleepTimerFadeOut")
    /** Audiobook player: skip silence on or off; this device only. */
    data object AudioSkipSilence : PreferencesKey("AudioSkipSilence")
    /** Audiobook player: volume boost in dB (0, 3 or 6); this device only. */
    data object AudioVolumeBoostDb : PreferencesKey("AudioVolumeBoostDb")
    /** Audiobook player: resume a little earlier after a pause; this device only. */
    data object AudioSmartRewind : PreferencesKey("AudioSmartRewind")
    /** Audiobook smart rewind: where and when playback last paused, so a restart can still rewind. */
    data object AudioLastPause : PreferencesKey("AudioLastPause")
    /** Device-local recovery of the car's selected offline source after the service process is reclaimed. */
    data class CarLastSelection(val profileId: String) : PreferencesKey("CarLastSelection:$profileId")
    data object ReaderCustomFonts : PreferencesKey("ReaderCustomFonts")
    data object DatabaseSchemaVersion : PreferencesKey("DatabaseSchemaVersion")
    data object FileLoggingEnabled : PreferencesKey("FileLoggingEnabled")
    data object FileLoggingCrashesOnly : PreferencesKey("FileLoggingCrashesOnly")
    // "true" or "false"; absent until answered (Settings or the first-launch question).
    data object UsageDataSharing : PreferencesKey("UsageDataSharing")
    /** True once the person answered the usage-data question on this phone (the saved default `true` is not an answer). Local only. */
    data object UsageDataSharingAnswered : PreferencesKey("UsageDataSharingAnswered")
    /** True once the install's referrer was handed to analytics while sharing was on (or the store has none). Local only. */
    data object InstallAttributionDone : PreferencesKey("InstallAttributionDone")
    /** The Parrot Cloud user ID PostHog was last told (identify), so a later sign-out resets it once. */
    data object PostHogIdentifiedUser : PreferencesKey("PostHogIdentifiedUser")
    data object CurrentlyReading : PreferencesKey("CurrentlyReading")
    /** True after the reader cleared the current book on purpose, so no last-read fallback fills the card. */
    data object CurrentlyReadingCleared : PreferencesKey("CurrentlyReadingCleared")
    data object BubblePosition : PreferencesKey("BubblePosition")
    data object OpenLastBookOnLaunch : PreferencesKey("OpenLastBookOnLaunch")
    /** The export sheet's last format (a HighlightExportFormat name); this device only. */
    data object HighlightExportFormat : PreferencesKey("HighlightExportFormat")
    /** "Look up" in the reader: "parrot" (default), "ask" or "app:<id>" (a LookupChoice key); this device only. */
    data object LookupChoice : PreferencesKey("LookupChoice")
    /** Ordered reader shortcut IDs. An empty JSON array puts every action in More. */
    data object SelectionMenuShortcuts : PreferencesKey("SelectionMenuShortcuts")
    data object SelectionMenuOpening : PreferencesKey("SelectionMenuOpening")
    data object SelectionMenuPreview : PreferencesKey("SelectionMenuPreview")
    /** "off" hides the "Who is this?" X-Ray strip in the selection menu; absent means shown. */
    data object SelectionMenuXRay : PreferencesKey("SelectionMenuXRay")
    /** The web translator ("google" or "deepl"); absent means Google Translate. */
    data object WebTranslator : PreferencesKey("WebTranslator")
    /** Whether the selection card offers Translate; absent means on. */
    data object TranslateEnabled : PreferencesKey("TranslateEnabled")
    /** True once the person saw that Translate sends the selected text out of the device. */
    data object TranslateNoticeAccepted : PreferencesKey("TranslateNoticeAccepted")
    /** The language the person wants sentences translated into (a base tag); absent means the app's language. */
    data object LanguageTarget : PreferencesKey("LanguageTarget")
    /** A book's language mode ("off", "sheet" or "bilingual"); this device only. */
    data class BookLanguageMode(val bookUuid: String) : PreferencesKey("BookLanguageMode_$bookUuid")
    /** The language a book is translated into (a base tag); this device only. Absent means [LanguageTarget]. */
    data class BookLanguageTarget(val bookUuid: String) : PreferencesKey("BookLanguageTarget_$bookUuid")
    /** The quote card's last style (a QuoteCardStyle name); this device only. */
    data object QuoteCardStyle : PreferencesKey("QuoteCardStyle")
    /** The quote card's last format (a QuoteCardFormat name); this device only. */
    data object QuoteCardFormat : PreferencesKey("QuoteCardFormat")
    /** Readwise's first-send notice was accepted on this device (never synced). */
    data object ReadwiseNoticeAccepted : PreferencesKey("ReadwiseNoticeAccepted")
    /** Send reading status, progress and rating to Hardcover: on or off (the token is per profile and local). */
    data object HardcoverEnabled : PreferencesKey("HardcoverEnabled")
    /** The reader's confirmed Hardcover match (and rating) for one book. */
    data class HardcoverLink(val bookUuid: String) : PreferencesKey("HardcoverLink:$bookUuid")
    /** What was last sent to Hardcover for one book; this device only. */
    data class HardcoverPush(val bookUuid: String) : PreferencesKey("HardcoverPush:$bookUuid")
    data object InstallationDeviceId : PreferencesKey("InstallationDeviceId")
    /** Prepared chapters go to the user's own Dropbox automatically; off by default, this device only. */
    data object PreparedAudioDropboxSend : PreferencesKey("PreparedAudioDropboxSend")
    /** Sending prepared audio to Dropbox may also use mobile data; off by default, this device only. */
    data object PreparedAudioDropboxMobileData : PreferencesKey("PreparedAudioDropboxMobileData")

    /** Counts up whenever a Dropbox sign-in finishes, so the prepared-audio sender resumes (also after a re-consent). */
    data object PreparedAudioDropboxSignIns : PreferencesKey("PreparedAudioDropboxSignIns")

    /** The books whose "Use this audio on your other devices" offer the user answered Not now (comma separated book ids). */
    data object PreparedAudioDropboxOfferDismissed : PreferencesKey("PreparedAudioDropboxOfferDismissed")
    data object ShowContinueReading : PreferencesKey("ShowContinueReading")
    data object RegisteredServers : PreferencesKey("RegisteredServers")
    data object CatalogueSources : PreferencesKey("CatalogueSources")
    data object CatalogueAccessStatus : PreferencesKey("CatalogueAccessStatus")
    data object OpdsCredentials : PreferencesKey("OpdsCredentials")
    data object CatalogueAccessGenerations : PreferencesKey("CatalogueAccessGenerations")
    data object ServerCredentials : PreferencesKey("ServerCredentials")
    data object SkippedLogin : PreferencesKey("SkippedLogin")
    data object BookListFilterSort : PreferencesKey("BookListFilterSort")
    data object RecentLibrarySearches : PreferencesKey("RecentLibrarySearches")
    data class RecentBookSearches(val serverId: String, val bookUuid: String) :
        PreferencesKey("RecentBookSearches_${serverId}_$bookUuid")
    /** The last-read time (epoch ms) of the return "Previously..." was last offered for, so a restart does not offer it again. */
    data class PreviouslyOffered(val serverId: String, val bookUuid: String) :
        PreferencesKey("PreviouslyOffered_${serverId}_$bookUuid")
    data class FurthestReadPosition(val serverId: String, val bookUuid: String) :
        PreferencesKey("FurthestReadPosition_${serverId}_$bookUuid")

    /** The pair of places the person last chose between for a book (a signature, this device only). */
    data class PositionChoice(val serverId: String, val bookUuid: String) :
        PreferencesKey("PositionChoice_${serverId}_$bookUuid")

    /** Pronunciation fixes for read-aloud: a JSON list per scope (`book:<uuid>`, `series:<name>` or `all`); this device only. */
    data class PronunciationRules(val scope: String) : PreferencesKey("PronunciationRules_$scope")

    /** The series keys of a book, one per line, remembered when the reader opens it so a series rule reaches it without the reader. */
    data class PronunciationSeries(val bookUuid: String) : PreferencesKey("PronunciationSeries_$bookUuid")

    /** The last problem each extra sync destination (KOReader sync) reported, by destination id, so it shows at app start; cleared by a run that succeeds. */
    data object SyncDestinationIssues : PreferencesKey("SyncDestinationIssues")

    /** The running day of sync runs for the daily analytics summary; this device only. */
    data object SyncDailyTotals : PreferencesKey("SyncDailyTotals")

    /** The audio file of a multi-file narration chapter a position was saved in (Android Auto), for the same chapter and time; this device only. */
    data class NarrationAudioFile(val serverId: String, val bookUuid: String) :
        PreferencesKey("NarrationAudioFile_${serverId}_$bookUuid")

    data object PositionChoiceIndex : PreferencesKey("PositionChoiceIndex")

    /** Book id changes whose settings still have to follow the book: lines `from<TAB>into<TAB>profile`, written before the database commit, cleared when the settings moved. */
    data object PendingBookSettingsMoves : PreferencesKey("PendingBookSettingsMoves")

    /** A profile's audiobook Up next queue (JSON list of server and book ids); this device only. */
    data class AudiobookQueue(val profileId: String) : PreferencesKey("AudiobookQueue_$profileId")

    /** An Audiobookshelf book's chapter list as the server last gave it (JSON), so the player shows it offline; this device only. */
    data class AudiobookChapters(val serverId: String, val bookUuid: String) : PreferencesKey("AudiobookChapters_${serverId}_$bookUuid")

    /** The sentence read aloud last reached in a book, for Listen after a reopen (RA-12). */
    data class ReadAloudSentencePlace(val serverId: String, val bookUuid: String) :
        PreferencesKey("ReadAloudSentencePlace_${serverId}_$bookUuid")

    /** The books of a server that have a [ReadAloudSentencePlace], so removing the server forgets them. */
    data class ReadAloudSentencePlaceBooks(val serverId: String) :
        PreferencesKey("ReadAloudSentencePlaceBooks_$serverId")

    /** The comic reader's Fit and Two pages, one setting for all comics, and the tap guide seen. */
    data object ComicReader : PreferencesKey("ComicReader")
    /** The web reader's panels dock beside the page instead of floating over it (this browser only). */
    data object ReaderControlsHintSeen : PreferencesKey("ReaderControlsHintSeen")
    data object ReaderPanelPinned : PreferencesKey("ReaderPanelPinned")

    /** A language whose one-time "download this voice" offer got an answer (Download or No thanks), per book language code. */
    data class VoiceOfferAnswered(val language: String) : PreferencesKey("VoiceOfferAnswered_$language")

    /** The Supertonic voice picked last on this device, offered when a Kokoro voice falls behind (RA-3). */
    data object LastSupertonicVoice : PreferencesKey("LastSupertonicVoice")

    /** A comic's reading direction as the reader chose it; ComicInfo.xml decides until then. */
    data class ComicRightToLeft(val serverId: String, val bookUuid: String) :
        PreferencesKey("ComicRightToLeft_${serverId}_$bookUuid")

    data object StatisticsRange : PreferencesKey("StatisticsRange")

    /** The open reader session so far, kept until the reader saves it (OpenReadingSession). */
    data object OpenReadingSession : PreferencesKey("OpenReadingSession")
    data object ThemeMode : PreferencesKey("ThemeMode")

    /** The "Read later" shelf made for shared text and links, kept by id so a rename or another language finds it. */
    data object ReadLaterShelfId : PreferencesKey("ReadLaterShelfId")

    /** "Stay here" answers to the linked resume prompt, newest last. */
    data object DismissedLinkedResume : PreferencesKey("DismissedLinkedResume")

    /** Server books whose "Send your edits" offer got "Not now", as `<serverId>|<bookUuid>`. */
    data object DeclinedSendEdits : PreferencesKey("DeclinedSendEdits")

    /** "Update my other servers as I read"; on when unset. */
    data object UpdateLinkedCopies : PreferencesKey("UpdateLinkedCopies")

    /** "Ask this book": a profile's typed-in AI service, its key included, in one record (user scoped; removed with the profile). */
    data object AskService : PreferencesKey("AskService")

    /** "Your own speech server": a profile's typed-in text-to-speech server and its key in one record (user scoped; removed with the profile). */
    data object SpeechEndpoint : PreferencesKey("SpeechEndpoint")

    /** Consent to send read text to the cloud recap API; off when unset. */
    data object CloudRecapsEnabled : PreferencesKey("CloudRecapsEnabled")
    data object CloudStoredRecapsEnabled : PreferencesKey("CloudStoredRecapsEnabledV2")
    data object CloudRecapConsentAccount : PreferencesKey("CloudRecapConsentAccountV2")
    data object RecapPresentation : PreferencesKey("RecapPresentation")
    data object RecapAllowedAccount : PreferencesKey("RecapAllowedAccount")

    /** Recap session ids whose reader banner was dismissed, newest last. */
    data object DismissedRecapBanners : PreferencesKey("DismissedRecapBanners")

    /** The library note offering to add local books to Parrot Cloud, hidden once dismissed. */
    data object CloudBackupNoteDismissed : PreferencesKey("CloudBackupNoteDismissed")

    /** The starter books were offered to this profile's library, at its first load: never again. */
    data object StarterLibraryOffered : PreferencesKey("StarterLibraryOffered")

    /** How far the starter books got (tries, files added), so an interrupted add is finished at the next start, a few times at most. */
    data object StarterLibraryProgress : PreferencesKey("StarterLibraryProgress")

    /** Wide web: the library's filter column hidden by its Filters button; shown when unset. */
    data object LibraryFilterColumnHidden : PreferencesKey("LibraryFilterColumnHidden")

    /** The tab (Home, Library, Saved, You) the app was last on; this device only. */
    data object LastHomeTab : PreferencesKey("LastHomeTab")

    /** When the app last went to the background (epoch millis), cleared when it comes forward; this device only. */
    data object LastHomeTabLeftAt : PreferencesKey("LastHomeTabLeftAt")

    // User profile keys (device-level, not user-scoped)
    data object UserProfiles : PreferencesKey("UserProfiles")
    data object ActiveProfileId : PreferencesKey("ActiveProfileId")
    data object ProfileMigrationVersion : PreferencesKey("ProfileMigrationVersion")
    data object CloudProfileLinks : PreferencesKey("CloudProfileLinks")

    data class CloudSessionAccount(val localProfileId: String) :
        PreferencesKey("cloud_session_account_$localProfileId")

    data class CloudReauthenticationAccount(val localProfileId: String) :
        PreferencesKey("cloud_reauthentication_account_$localProfileId")

    data class CloudSession(val localProfileId: String, val cloudUserId: String) :
        PreferencesKey("cloud_session_${localProfileId}_$cloudUserId")

    data class SyncCursor(val localProfileId: String, val cloudUserId: String) :
        PreferencesKey("sync_cursor_${localProfileId}_$cloudUserId")

    /** Set once the first pull of Parrot Cloud's preference rows finished for this profile and account; before it, nothing is pushed. */
    data class AppPreferenceSyncStarted(val localProfileId: String, val cloudUserId: String) :
        PreferencesKey("app_preference_sync_started_${localProfileId}_$cloudUserId")

    /** Parrot Cloud preference sync's record of which profile set each device-wide value on this phone; never synced. */
    data object AppPreferenceSyncProvenance : PreferencesKey("app_preference_sync_provenance")

    data class PendingCloudAuthentication(val localProfileId: String) :
        PreferencesKey("pending_cloud_authentication_$localProfileId")
    data class PendingCloudTermsAcceptance(val localProfileId: String) :
        PreferencesKey("pending_cloud_terms_acceptance_$localProfileId")

    /** A key known only by its stored name: how Parrot Cloud sync reads and writes keys it finds by scanning. */
    data class Named(val raw: String) : PreferencesKey(raw)

    /**
     * Dynamic key for user-scoped preferences.
     * Used to store per-user data like servers, credentials, settings.
     * Example: UserScoped("abc123", "RegisteredServers") -> "user_abc123_RegisteredServers"
     */
    data class UserScoped(val userId: String, val key: String) : PreferencesKey("user_${userId}_$key")
}

/** A write the store refused (web sealed storage full or unavailable). Callers that survive a refused write catch this, not every Exception. */
class SettingsWriteException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
