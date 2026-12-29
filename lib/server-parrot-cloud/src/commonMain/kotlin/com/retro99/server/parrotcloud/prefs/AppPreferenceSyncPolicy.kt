package com.retro99.server.parrotcloud.prefs

import co.touchlab.kermit.Logger
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.withSelectionMenuShortcutsLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** What a synced preference is stored as on this phone. */
enum class PrefKind { Bool, Long, Text }

/** What Parrot Cloud sync does with one [PreferencesKey] class. A test fails for a class not listed here. */
sealed interface PrefTreatment {
    /** Goes to Parrot Cloud as rows `pref_...`; [how] says under which portable name. */
    data class Synced(val how: String) : PrefTreatment

    /** Stays on this phone, for [reason]. */
    data class Local(val reason: String) : PrefTreatment
}

/**
 * The allow-list of preferences that go to Parrot Cloud (audit items 19, 20, 21, 27). A synced preference has a
 * portable name (the same on every phone: no profile id, no server id) and a value text. Everything else stays local,
 * above all secrets (owner decision for 1.0: none are synced). The rows ride the reader-settings sync, whose server
 * accepts only a key of letters, digits and `_` and a scalar value, so the row key is `pref_<sanitised name>` and the
 * exact name travels inside the value.
 */
object AppPreferenceSyncPolicy {
    const val ROW_PREFIX = "pref_"

    /** Separates a pronunciation rule's scope from its word, in the portable name. */
    const val SEP = '\u001f'

    /** Separates a name from its value in a row; no name holds it. */
    const val ROW_SEP = '\u001d'
    private const val SEP2 = '\u001e'

    /** The server rejects a mutation whose JSON text is over this many BYTES (`octet_length(mutation_item::text)`). */
    const val MAX_MUTATION_BYTES = 8192

    /** The mutation's other fields: mutation id, entity type, operation, base revision, keys and the row key. */
    private const val MUTATION_OVERHEAD_BYTES = 450

    private class Static(val name: String, val kind: PrefKind, val userScoped: Boolean)

    private val statics = listOf(
        Static("ThemeMode", PrefKind.Text, false),
        Static("AudioSkipSilence", PrefKind.Bool, false),
        Static("AudioVolumeBoostDb", PrefKind.Long, false),
        Static("AudioSmartRewind", PrefKind.Bool, false),
        Static("SleepTimerCustomMinutes", PrefKind.Long, false),
        Static("SleepTimerFadeOut", PrefKind.Bool, false),
        Static("LookupChoice", PrefKind.Text, false),
        Static("SelectionMenuShortcuts", PrefKind.Text, false),
        Static("SelectionMenuOpening", PrefKind.Text, false),
        Static("SelectionMenuPreview", PrefKind.Text, false),
        Static("SelectionMenuXRay", PrefKind.Text, false),
        Static("WebTranslator", PrefKind.Text, false),
        Static("TranslateEnabled", PrefKind.Bool, false),
        Static("LanguageTarget", PrefKind.Text, false),
        Static("QuoteCardStyle", PrefKind.Text, false),
        Static("QuoteCardFormat", PrefKind.Text, false),
        Static("HighlightExportFormat", PrefKind.Text, false),
        Static("OpenLastBookOnLaunch", PrefKind.Bool, false),
        Static("ShowContinueReading", PrefKind.Bool, false),
        Static("StatisticsRange", PrefKind.Text, false),
        Static("ReadLaterShelfId", PrefKind.Text, false),
        Static("HardcoverEnabled", PrefKind.Bool, false),
        Static("ComicReader", PrefKind.Text, true),
        Static("BookListFilterSort", PrefKind.Text, true),
        Static("UpdateLinkedCopies", PrefKind.Text, true),
        Static("RecapPresentation", PrefKind.Text, true),
        Static("StarterLibraryOffered", PrefKind.Text, true),
        Static("CloudBackupNoteDismissed", PrefKind.Text, true),
    )
    private val staticByName = statics.associateBy { it.name }

    private const val QUEUE = "AudiobookQueue"

    /** One row per Parrot Cloud queue entry, `queue:<book id>`, value its position: a long queue never exceeds the mutation cap (QA-BUG-0539). The row [QUEUE] is the old whole-list form, still read. */
    private const val QUEUE_ENTRY = "queue:"
    private const val CAST = ":CastEnabled"
    private const val HARDCOVER = ":HardcoverLink"
    private const val LANGUAGE_MODE = ":LanguageMode"
    private const val COMIC_RTL = ":ComicRightToLeft"
    private const val PRON = "pron:"
    private const val PRON_KEY = "PronunciationRules_"
    private val log = Logger.withTag("AppPreferenceSync")

    private const val CLOUD_COMIC_RTL = "ComicRightToLeft_${PARROT_CLOUD_SERVER_ID}_"

    /** Every [PreferencesKey] class and what sync does with it. */
    val treatment: Map<String, PrefTreatment> = buildMap {
        fun synced(vararg classes: String, how: String) = classes.forEach { put(it, PrefTreatment.Synced(how)) }
        fun local(reason: String, vararg classes: String) = classes.forEach { put(it, PrefTreatment.Local(reason)) }
        synced(
            "ThemeMode", "AudioSkipSilence", "AudioVolumeBoostDb", "AudioSmartRewind", "SleepTimerCustomMinutes",
            "SleepTimerFadeOut", "LookupChoice", "WebTranslator", "TranslateEnabled", "LanguageTarget",
            "SelectionMenuShortcuts", "SelectionMenuOpening", "SelectionMenuPreview", "SelectionMenuXRay",
            "QuoteCardStyle", "QuoteCardFormat", "HighlightExportFormat", "OpenLastBookOnLaunch",
            "ShowContinueReading", "StatisticsRange", "ReadLaterShelfId", "HardcoverEnabled", how = "app preference, same name",
        )
        synced(
            "ComicReader", "BookListFilterSort", "UpdateLinkedCopies", "RecapPresentation",
            "StarterLibraryOffered", "CloudBackupNoteDismissed", how = "profile preference, name without the profile",
        )
        synced("CastEnabled", how = "book:<uuid>:CastEnabled, Parrot Cloud books only (ids equal on every phone)")
        synced("HardcoverLink", how = "book:<uuid>:HardcoverLink (the match and rating, JSON), Parrot Cloud books and device books with a fingerprint id (ids equal on every phone of the account); the token and the sent state stay local")
        synced("BookLanguageMode", how = "book:<uuid>:LanguageMode, Parrot Cloud books only (ids equal on every phone)")
        synced("ComicRightToLeft", how = "book:<uuid>:ComicRightToLeft, Parrot Cloud books only (other server ids differ per phone)")
        synced("PronunciationRules", how = "pron:<scope><US><word>, one row per rule, removal is a tombstone")
        synced("AudiobookQueue", how = "queue:<book id> = position, one row per Parrot Cloud entry, merged with the phone's other entries (the old whole-list row AudiobookQueue is still read)")
        local("device identity or analytics state", "AnalyticsFirstLaunch", "AnalyticsActivated", "AnalyticsBookCompleted", "PostHogIdentifiedUser", "InstallAttributionDone", "InstallationDeviceId")
        local("consent: every phone asks its own user; never pulled, never pushed", "UsageDataSharing", "UsageDataSharingAnswered")
        local("first-pull marker of this phone: until set, a pull takes the account's values and nothing is pushed", "AppPreferenceSyncStarted")
        local("this phone's record of which profile set each device-wide value", "AppPreferenceSyncProvenance")
        local("migrated into reader settings, which sync", "ReaderSettings")
        local("device state: position or playback cache, open session, last pause", "AudioLastPause", "CarLastSelection", "CurrentlyReading", "CurrentlyReadingCleared", "OpenReadingSession", "FurthestReadPosition", "PositionChoice", "PositionChoiceIndex", "PreviouslyOffered", "NarrationAudioFile", "ReadAloudSentencePlace", "ReadAloudSentencePlaceBooks", "AudiobookChapters", "RecentLibrarySearches", "RecentBookSearches", "PronunciationSeries")
        local("custom font files are on the phone only", "ReaderCustomFonts")
        local("per-book translation language of this phone; the app-wide LanguageTarget syncs as the default", "BookLanguageTarget")
        local("database or logging of this phone", "DatabaseSchemaVersion", "FileLoggingEnabled", "FileLoggingCrashesOnly", "PendingBookSettingsMoves")
        local("the reading-controls hint is learned on this device", "ReaderControlsHintSeen")
        local("layout of this device", "BubblePosition", "ReaderPanelPinned", "LibraryFilterColumnHidden", "LastSupertonicVoice", "LastHomeTab", "LastHomeTabLeftAt")
        local("first-run onboarding progress, this device only for now (QA-BUG-2627)", "OnboardingState")
        local("first-time guide: which tips this install has met; a new phone teaches its own (decision 2)", "FirstTimeGuide")
        local("privacy notice accepted per device, shown where data leaves", "TranslateNoticeAccepted", "ReadwiseNoticeAccepted")
        local("what was last sent to Hardcover, per book: it follows the account's own library entry", "HardcoverPush")
        local("voice pack offer answered per device: the pack downloads per phone, so each phone offers it once", "VoiceOfferAnswered")
        local("per-device Dropbox link and its choices", "PreparedAudioDropboxSend", "PreparedAudioDropboxMobileData", "PreparedAudioDropboxSignIns", "PreparedAudioDropboxOfferDismissed")
        local("the stored list holds headers and ids of this phone: the servers' definitions (no secret) sync as src: rows by ServerSourceDefinitions", "RegisteredServers", "CatalogueSources")
        local("device state of a source: access check, sign-in skip, issues, dismissed notices", "CatalogueAccessStatus", "CatalogueAccessGenerations", "SkippedLogin", "SyncDestinationIssues", "SyncDailyTotals", "DeclinedSendEdits", "DismissedLinkedResume")
        local("secret: its key never syncs; its address stays local too; the model and voice wait in the row tts:endpoint:<fingerprint of the address> (SpeechEndpointDefinitions)", "SpeechEndpoint")
        local("secret: never synced in 1.0 (the Ask service's model waits in the row ask:service:<fingerprint of the address>, without the address and the key)", "OpdsCredentials", "ServerCredentials", "AskService", "CloudSession", "CloudSessionAccount", "CloudReauthenticationAccount", "PendingCloudAuthentication", "PendingCloudTermsAcceptance", "SyncCursor")
        local("recap consent is server-owned: a bare flag would claim consent without the server call", "CloudRecapsEnabled", "CloudStoredRecapsEnabled", "CloudRecapConsentAccount", "RecapAllowedAccount", "DismissedRecapBanners")
        local("starter add progress is device work state", "StarterLibraryProgress")
        local("profiles: display name and avatar travel with the cloud profile (item 26)", "UserProfiles", "ActiveProfileId", "ProfileMigrationVersion", "CloudProfileLinks")
        local("generic carriers; the key they carry is classified by its name", "UserScoped", "Named")
    }

    /** The row key for [name]: its own letters, digits and `_`, else a sanitised form with a hash so two names never share a row. */
    fun rowKey(name: String): String {
        if (name.all { it.code < 128 && (it.isLetterOrDigit() || it == '_') } && name.length <= 100) return ROW_PREFIX + name
        val clean = name.map { if (it.code < 128 && it.isLetterOrDigit()) it else '_' }.joinToString("").take(80)
        return ROW_PREFIX + clean + "_x" + fnv(name)
    }

    private fun fnv(text: String): String {
        var hash = 0x811c9dc5.toInt()
        text.encodeToByteArray().forEach { hash = (hash xor (it.toInt() and 0xff)) * 16777619 }
        return hash.toUInt().toString(16).padStart(8, '0')
    }

    /** A row's JSON-string value: the name and the value (null is "removed on that phone"). */
    fun encodeRow(name: String, value: String?): String =
        Json.encodeToString(String.serializer(), name + ROW_SEP + if (value == null) "U" else "V$value")

    /** The name and value (null for removed) a row carries, or null for a row this build cannot read. */
    fun decodeRow(rowValue: String): Pair<String, String?>? =
        runCatching { Json.decodeFromString(String.serializer(), rowValue) }.getOrNull()?.let(::decodeText)

    /** [decodeRow] for the string the row's JSON holds (what a pulled payload carries). */
    fun decodeText(text: String): Pair<String, String?>? {
        val at = text.indexOf(ROW_SEP)
        if (at < 1 || at + 1 >= text.length) return null
        return when (text[at + 1]) {
            'U' -> text.substring(0, at) to null
            'V' -> text.substring(0, at) to text.substring(at + 2)
            else -> null
        }
    }

    /** The [PreferencesKey] class a portable [name] belongs to, or null for a name this build never made. */
    private fun classOf(name: String): String? = when {
        name in staticByName -> name
        name == QUEUE || name.startsWith(QUEUE_ENTRY) -> "AudiobookQueue"
        name.startsWith("book:") && name.endsWith(CAST) -> "CastEnabled"
        name.startsWith("book:") && name.endsWith(HARDCOVER) -> "HardcoverLink"
        name.startsWith("book:") && name.endsWith(LANGUAGE_MODE) -> "BookLanguageMode"
        name.startsWith("book:") && name.endsWith(COMIC_RTL) -> "ComicRightToLeft"
        name.startsWith(PRON) && SEP in name -> "PronunciationRules"
        else -> null
    }

    /** Whether this build syncs the portable [name]: its class is classified Synced in [treatment] (a row of a newer version is left alone). */
    fun knows(name: String, treatment: Map<String, PrefTreatment> = this.treatment): Boolean =
        isDefinitionName(name) || classOf(name)?.let { treatment[it] is PrefTreatment.Synced } == true

    /**
     * A row of a definition kind (servers `src:<type>:<fingerprint>`, the Ask service `ask:service:<fingerprint>`, speech server `tts:endpoint:<fingerprint>`, favorites `book:<id>:Favorite`): taken and given by
     * a [com.retro99.server.api.SyncedDefinitions], not read from Preferences by key. Secrets are never part of one.
     */
    fun isDefinitionName(name: String): Boolean =
        name.startsWith("src:") || name.startsWith("$ASK_NAME:") || name == ProfileDefinitions.NAME ||
            name.startsWith("$SPEECH_NAME:") || name.startsWith("book:") && name.endsWith(FAVORITE)

    /** The older fixed `ask:service` and `tts:endpoint` are no row of this build: the server deletes them (QA-BUG-3401), nothing lists or takes them. */
    const val ASK_NAME = "ask:service"
    private const val SPEECH_NAME = "tts:endpoint"
    private const val FAVORITE = ":Favorite"

    /** The books whose per-book [name] is synced: Parrot Cloud books, and for the Hardcover match also fingerprint-id device books. */
    fun syncedBooksFor(name: String, cloud: Set<String>, fingerprint: Set<String>): Set<String> =
        if (name.endsWith(HARDCOVER)) cloud + fingerprint else cloud

    /** A Hardcover match [value] of [name] with its title emptied (Hardcover's title is the book's title); any other value as it is. */
    fun withoutHardcoverTitle(name: String, value: String): String {
        if (!name.endsWith(HARDCOVER)) return value
        val obj = runCatching { lenient.parseToJsonElement(value) as? JsonObject }.getOrNull() ?: return value
        return if ("title" in obj) JsonObject(obj + ("title" to JsonPrimitive(""))).toString() else value
    }

    /** A pulled Hardcover match [pulled] of [name] with an empty title takes the title of this phone's own match [local] when both name the same book and edition; any other value as it is. */
    fun withLocalHardcoverTitle(name: String, pulled: String, local: String?): String {
        if (!name.endsWith(HARDCOVER) || local == null) return pulled
        val obj = runCatching { lenient.parseToJsonElement(pulled) as? JsonObject }.getOrNull() ?: return pulled
        val localObj = runCatching { lenient.parseToJsonElement(local) as? JsonObject }.getOrNull() ?: return pulled
        // Another phone may have matched another book or edition: its empty title stays empty.
        if (localObj["bookId"] != obj["bookId"] || localObj["editionId"] != obj["editionId"]) return pulled
        val title = (localObj["title"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotEmpty() } ?: return pulled
        val empty = (obj["title"] as? JsonPrimitive)?.let { it.isString && it.content.isEmpty() } == true
        return if (empty) JsonObject(obj + ("title" to title)).toString() else pulled
    }

    /** The book id inside a per-book portable [name], or null. */
    fun bookIdOf(name: String): String? =
        if (name.startsWith("book:")) name.removePrefix("book:").substringBeforeLast(':') else null

    /** The ids of every book that has a per-book preference stored under [keys] (the comic direction is per profile). */
    fun bookIds(keys: Set<String>, profileId: String): Set<String> = keys.mapNotNullTo(mutableSetOf()) {
        when {
            it.startsWith("CastEnabled:") -> it.removePrefix("CastEnabled:")
            it.startsWith("HardcoverLink:") -> it.removePrefix("HardcoverLink:")
            it.startsWith("BookLanguageMode_") -> it.removePrefix("BookLanguageMode_")
            it.startsWith("user_${profileId}_$CLOUD_COMIC_RTL") -> it.removePrefix("user_${profileId}_$CLOUD_COMIC_RTL")
            else -> null
        }
    }

    /**
     * The stored key behind a portable [name] whose value is one per phone, not per profile (an app preference or a
     * pronunciation list), or null for a per-profile or per-book name. Per-book names are left out on purpose: they
     * follow the book's library row, and will be re-keyed by file fingerprint.
     */
    fun deviceWideKey(name: String): String? = when {
        staticByName[name]?.userScoped == false -> name
        name.startsWith(PRON) && SEP in name -> PRON_KEY + unesc(name.removePrefix(PRON).substringBefore(SEP))
        else -> null
    }

    /** Every device-wide synced value this phone holds now: stored key -> its text. */
    fun deviceWide(preferences: Preferences, treatment: Map<String, PrefTreatment> = this.treatment): Map<String, String> {
        val keys = preferences.keyNames()
        return buildMap {
            for (spec in statics) {
                if (spec.userScoped || treatment[spec.name] !is PrefTreatment.Synced || spec.name !in keys) continue
                read(preferences, spec.name, spec.kind)?.let { put(spec.name, it) }
            }
            if (treatment["PronunciationRules"] is PrefTreatment.Synced) {
                keys.filter { it.startsWith(PRON_KEY) }.forEach { key -> read(preferences, key, PrefKind.Text)?.let { put(key, it) } }
            }
        }
    }

    /** Writes a device-wide stored key back as [deviceWide] read it (null: the key is removed). */
    fun restore(preferences: Preferences, stored: String, value: String?) =
        write(preferences, PreferencesKey.Named(stored), staticByName[stored]?.kind ?: PrefKind.Text, value)

    /** Whether the stored key [stored] may be a synced one of any profile, to skip the work for the rest (the common case). */
    fun isCandidate(stored: String): Boolean =
        stored in staticByName || stored.startsWith("${QUEUE}_") || stored.startsWith("CastEnabled:") || stored.startsWith("HardcoverLink:") ||
            stored.startsWith("BookLanguageMode_") || stored.startsWith(PRON_KEY) || isDefinitionKey(stored) ||
            stored.startsWith("user_") && (CLOUD_COMIC_RTL in stored || statics.any { it.userScoped && stored.endsWith("_${it.name}") })

    /** The stored lists a definition is built from (servers, catalogue sources, the Ask service, the speech endpoint): a change there is a candidate. */
    private fun isDefinitionKey(stored: String) = stored.startsWith("user_") &&
        (stored.endsWith("_RegisteredServers") || stored.endsWith("_CatalogueSources") || stored.endsWith("_AskService") || stored.endsWith("_SpeechEndpoint"))

    /**
     * The portable name -> value text of every synced preference this phone holds for [profileId]. A class synced only
     * when [treatment] says Synced (the one source of truth); a per-book choice only for a book in [cloudBookIds]
     * (a Parrot Cloud book, whose id is the same on every phone). The Hardcover match also for a book in
     * [fingerprintBookIds]: a device book whose id is its file's fingerprint, the same on every phone of the account.
     */
    fun snapshot(
        preferences: Preferences,
        profileId: String,
        cloudBookIds: Set<String> = emptySet(),
        treatment: Map<String, PrefTreatment> = this.treatment,
        fingerprintBookIds: Set<String> = emptySet(),
    ): Map<String, String> = collect(preferences, profileId, cloudBookIds, treatment, fingerprintBookIds).first

    /** [snapshot] and the names whose value is too large for one push: those keep their last synced row. */
    fun collect(
        preferences: Preferences,
        profileId: String,
        cloudBookIds: Set<String>,
        treatment: Map<String, PrefTreatment> = this.treatment,
        fingerprintBookIds: Set<String> = emptySet(),
    ): Pair<Map<String, String>, Set<String>> {
        fun synced(cls: String) = treatment[cls] is PrefTreatment.Synced
        val keys = preferences.keyNames()
        val user = "user_${profileId}_"
        val out = linkedMapOf<String, String>()
        for (spec in statics) {
            if (!synced(spec.name)) continue
            val stored = if (spec.userScoped) user + spec.name else spec.name
            if (stored !in keys) continue
            out[spec.name] = read(preferences, stored, spec.kind) ?: continue
        }
        for (stored in keys) {
            when {
                synced("CastEnabled") && stored.startsWith("CastEnabled:") &&
                    stored.removePrefix("CastEnabled:") in cloudBookIds -> read(preferences, stored, PrefKind.Bool)
                    ?.let { out["book:${stored.removePrefix("CastEnabled:")}$CAST"] = it }
                synced("HardcoverLink") && stored.startsWith("HardcoverLink:") &&
                    stored.removePrefix("HardcoverLink:") in cloudBookIds + fingerprintBookIds -> read(preferences, stored, PrefKind.Text)
                    ?.let { out["book:${stored.removePrefix("HardcoverLink:")}$HARDCOVER"] = it }
                synced("BookLanguageMode") && stored.startsWith("BookLanguageMode_") &&
                    stored.removePrefix("BookLanguageMode_") in cloudBookIds -> read(preferences, stored, PrefKind.Text)
                    ?.let { out["book:${stored.removePrefix("BookLanguageMode_")}$LANGUAGE_MODE"] = it }
                synced("ComicRightToLeft") && stored.startsWith(user + CLOUD_COMIC_RTL) &&
                    stored.removePrefix(user + CLOUD_COMIC_RTL) in cloudBookIds -> read(preferences, stored, PrefKind.Text)
                    ?.let { out["book:${stored.removePrefix(user + CLOUD_COMIC_RTL)}$COMIC_RTL"] = it }
                synced("PronunciationRules") && stored.startsWith("PronunciationRules_") -> read(preferences, stored, PrefKind.Text)?.let { json ->
                    val scope = stored.removePrefix("PronunciationRules_")
                    // Two rules for one word (another case or spacing): the voice takes the first, so the account gets the first.
                    rules(json).forEach { out.getOrPut(pronName(scope, it.word)) { esc(it.word) + SEP2 + esc(it.sounds) } }
                }
                synced("AudiobookQueue") && stored == "${QUEUE}_$profileId" -> read(preferences, stored, PrefKind.Text)?.let { json ->
                    val cloud = runCatching { queue(json) }.getOrDefault(emptyList()).filter { it.serverId == PARROT_CLOUD_SERVER_ID }
                    cloud.distinctBy { it.bookUuid }.forEachIndexed { position, entry -> out[QUEUE_ENTRY + entry.bookUuid] = position.toString() }
                    // The whole-list row stays beside the entry rows: a phone still on 1.0.2 reads only this one (QA-BUG-0539).
                    // A queue too long for one row writes no whole-list row and leaves the account's as it was: a 1.0.2 phone replaces its queue with
                    // that row, so a truncated prefix would delete its other entries (QA-BUG-2221).
                    if (cloud.isNotEmpty()) out[QUEUE] = Json.encodeToString(ListSerializer(QueuedEntry.serializer()), cloud.distinctBy { it.bookUuid })
                }
            }
        }
        val (fits, tooLarge) = out.entries.partition { (name, value) -> fits(name, value) }
        return fits.associate { it.key to it.value } to tooLarge.mapTo(linkedSetOf()) { it.key }
    }

    /**
     * The pulled [items] without the whole-list queue row once the account holds `queue:` entry rows ([accountNames]: the names of its
     * rows, removed ones included). A tombstoned `queue:` row counts: a stale whole-list snapshot would otherwise bring back the entries
     * removed. That row is only for phones on 1.0.2; a new phone writes it but reads the entry rows, because the row is last-write-wins
     * and a concurrent add or a stale 1.0.2 push would otherwise drop an entry here and then tombstone it everywhere (QA-BUG-0539).
     */
    fun withoutLegacyQueue(items: List<Pair<String, String?>>, accountNames: Collection<String>): List<Pair<String, String?>> =
        if (items.none { it.first == QUEUE } || (accountNames.asSequence() + items.asSequence().map { it.first }).none { it.startsWith(QUEUE_ENTRY) }) items
        else items.filter { it.first != QUEUE }

    /** Bytes of the whole mutation for [name] and [value], as the server counts them (UTF-8, not characters). */
    fun mutationBytes(name: String, value: String?): Int =
        encodeRow(name, value).encodeToByteArray().size + rowKey(name).length + MUTATION_OVERHEAD_BYTES

    /** Whether one push of [name] and [value] stays under the server's [MAX_MUTATION_BYTES]. */
    fun fits(name: String, value: String?): Boolean = mutationBytes(name, value) <= MAX_MUTATION_BYTES

    /** Whether [value] is acceptable for [name] on this build, so a bad pulled row is dropped, not applied. */
    fun accepts(name: String, value: String?, treatment: Map<String, PrefTreatment> = this.treatment): Boolean {
        if (!knows(name, treatment)) return false
        if (value == null) return true
        // A definition's own kind judges the text (its owner checks it in AppPreferenceSync); here only the size.
        if (isDefinitionName(name)) return fits(name, value)
        if (!fits(name, value)) return false
        val kind = staticByName[name]?.kind ?: when {
            name.endsWith(CAST) -> PrefKind.Bool
            name.endsWith(HARDCOVER) -> return hardcoverLinkIsSane(value)
            name.startsWith(PRON) -> return value.contains(SEP2) && !value.startsWith(SEP2)
            name == QUEUE -> return runCatching { queue(value) }.isSuccess
            name.startsWith(QUEUE_ENTRY) -> return name.length in QUEUE_ENTRY.length + 1..QUEUE_ENTRY.length + 100 && value.toIntOrNull()?.let { it >= 0 } == true
            else -> PrefKind.Text
        }
        return when (kind) {
            PrefKind.Bool -> value == "true" || value == "false"
            PrefKind.Long -> value.toLongOrNull() != null
            PrefKind.Text -> true
        }
    }

    /**
     * A match pulled from the cloud makes this phone create and change entries in the reader's Hardcover library, so its fields must
     * be plausible: a Hardcover book id, an edition id, a page count a book can have, a half-step rating, a title of normal length.
     */
    private fun hardcoverLinkIsSane(value: String): Boolean {
        val obj = runCatching { lenient.parseToJsonElement(value) as? JsonObject }.getOrNull() ?: return false
        fun number(key: String): JsonPrimitive? = (obj[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
        fun long(key: String): Long? = number(key)?.let { if (it.isString) null else it.longOrNull }
        if ((long("bookId") ?: return false) <= 0) return false
        if (number("editionId") != null && (long("editionId") ?: return false) <= 0) return false
        if (number("pages") != null && (long("pages") ?: return false) !in 1..100_000) return false
        if (number("rating") != null) {
            val rating = number("rating")?.takeIf { !it.isString }?.doubleOrNull ?: return false
            if (rating < 0.5 || rating > 5.0 || rating * 2 != kotlin.math.floor(rating * 2)) return false
        }
        val title = number("title")
        if (title != null && (!title.isString || title.content.length > 300)) return false
        return true
    }

    /** Writes a pulled [value] (null: removed) of [name] into [preferences]. The caller checked [accepts]. */
    fun apply(preferences: Preferences, profileId: String, name: String, value: String?) {
        val user = "user_${profileId}_"
        staticByName[name]?.let { spec ->
            val key = PreferencesKey.Named(if (spec.userScoped) user + spec.name else spec.name)
            write(preferences, key, spec.kind, value)
            return
        }
        when {
            name.startsWith("book:") && name.endsWith(CAST) ->
                write(preferences, PreferencesKey.Named("CastEnabled:${name.removePrefix("book:").removeSuffix(CAST)}"), PrefKind.Bool, value)
            name.startsWith("book:") && name.endsWith(HARDCOVER) ->
                write(preferences, PreferencesKey.Named("HardcoverLink:${name.removePrefix("book:").removeSuffix(HARDCOVER)}"), PrefKind.Text, value)
            name.startsWith("book:") && name.endsWith(LANGUAGE_MODE) ->
                write(preferences, PreferencesKey.Named("BookLanguageMode_${name.removePrefix("book:").removeSuffix(LANGUAGE_MODE)}"), PrefKind.Text, value)
            name.startsWith("book:") && name.endsWith(COMIC_RTL) ->
                write(preferences, PreferencesKey.Named(user + CLOUD_COMIC_RTL + name.removePrefix("book:").removeSuffix(COMIC_RTL)), PrefKind.Text, value)
            name.startsWith(PRON) -> applyAll(preferences, profileId, listOf(name to value))
            name.startsWith(QUEUE_ENTRY) -> {
                val key = PreferencesKey.Named("${QUEUE}_$profileId")
                val id = name.removePrefix(QUEUE_ENTRY)
                val all = read(preferences, key.name, PrefKind.Text)?.let { runCatching { queue(it) }.getOrNull() }.orEmpty()
                val cloud = all.filter { it.serverId == PARROT_CLOUD_SERVER_ID && it.bookUuid != id }.toMutableList()
                // The row's position, kept inside the list: rows of one pull are applied from the lowest position up (applyAll).
                value?.toIntOrNull()?.let { cloud.add(it.coerceIn(0, cloud.size), QueuedEntry(PARROT_CLOUD_SERVER_ID, id)) }
                val merged = cloud + all.filter { it.serverId != PARROT_CLOUD_SERVER_ID }
                if (merged.isEmpty()) preferences.remove(key)
                else preferences.putString(key, Json.encodeToString(ListSerializer(QueuedEntry.serializer()), merged))
            }
            name == QUEUE -> {
                val key = PreferencesKey.Named("${QUEUE}_$profileId")
                val local = read(preferences, key.name, PrefKind.Text)?.let { runCatching { queue(it) }.getOrNull() }.orEmpty()
                    .filter { it.serverId != PARROT_CLOUD_SERVER_ID }
                val remote = value?.let(::queue).orEmpty()
                val merged = (remote + local).distinct()
                if (merged.isEmpty()) preferences.remove(key)
                else preferences.putString(key, Json.encodeToString(ListSerializer(QueuedEntry.serializer()), merged))
            }
        }
    }

    /**
     * [apply] for many pulled values: each scope's pronunciation list is read and written once, not once per rule.
     * A list for which [fresh] holds is another profile's: it is not merged into, this profile's list starts from the
     * pulled rules alone. Local rules the pull does not name stay exactly as they are, two spellings of one word included.
     */
    fun applyAll(preferences: Preferences, profileId: String, items: List<Pair<String, String?>>, fresh: (String) -> Boolean = { false }) {
        val (pron, rest) = items.partition { it.first.startsWith(PRON) }
        val (entries, other) = rest.partition { it.first.startsWith(QUEUE_ENTRY) }
        other.forEach { (name, value) -> apply(preferences, profileId, name, value) }
        entries.sortedBy { it.second?.toIntOrNull() ?: Int.MAX_VALUE }.forEach { (name, value) -> apply(preferences, profileId, name, value) }
        pron.groupBy { unesc(it.first.removePrefix(PRON).substringBefore(SEP)) }.forEach { (scope, group) ->
            val key = PreferencesKey.Named(PRON_KEY + scope)
            val local = if (fresh(key.name)) emptyList() else read(preferences, key.name, PrefKind.Text)?.let(::rules) ?: emptyList()
            val pulled = group.associate { (name, value) -> unesc(name.substringAfter(SEP)) to value }
            val (named, untouched) = local.partition { it.word.trim().lowercase() in pulled }
            val spellings = named.size - named.distinctBy { it.word.trim().lowercase() }.size
            if (spellings > 0) log.w { "pronunciation: $spellings extra local rule(s) for a word the account has a rule for were replaced by the account's" }
            val result = untouched + pulled.values.filterNotNull().map { Rule(unesc(it.substringBefore(SEP2)), unesc(it.substringAfter(SEP2))) }
            if (result.isEmpty()) preferences.remove(key)
            else preferences.putString(key, Json.encodeToString(ListSerializer(Rule.serializer()), result))
        }
    }

    /** The scope (`all`, `book:<id>`, `series:<name>`) of a pronunciation row [name]; null for any other row. */
    fun pronScopeOf(name: String): String? =
        if (name.startsWith(PRON)) unesc(name.removePrefix(PRON).substringBefore(SEP)) else null

    private fun pronName(scope: String, word: String) = "$PRON${esc(scope)}$SEP${esc(word.trim().lowercase())}"

    /** Escapes the three separators and the backslash, so a word or scope holding one still round-trips. */
    private fun esc(text: String): String = buildString {
        for (c in text) when (c) {
            '\\' -> append("\\\\")
            ROW_SEP -> append("\\d")
            SEP2 -> append("\\e")
            SEP -> append("\\f")
            else -> append(c)
        }
    }

    private fun unesc(text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                append(when (text[i + 1]) { 'd' -> ROW_SEP; 'e' -> SEP2; 'f' -> SEP; else -> text[i + 1] })
                i += 2
            } else {
                append(c)
                i++
            }
        }
    }

    private fun read(preferences: Preferences, stored: String, kind: PrefKind): String? = runCatching {
        val key = PreferencesKey.Named(stored)
        when (kind) {
            PrefKind.Bool -> preferences.getBoolean(key).toString()
            PrefKind.Long -> preferences.getLong(key).toString()
            PrefKind.Text -> preferences.getStringOrNull(key)
        }
    }.getOrNull()

    private fun write(preferences: Preferences, key: PreferencesKey, kind: PrefKind, value: String?) {
        if (key.name == PreferencesKey.SelectionMenuShortcuts.name) {
            return withSelectionMenuShortcutsLock {
                if (value == null) preferences.remove(key) else preferences.putString(key, value)
            }
        }
        if (value == null) return preferences.remove(key)
        when (kind) {
            PrefKind.Bool -> preferences.putBoolean(key, value == "true")
            PrefKind.Long -> preferences.putLong(key, value.toLong())
            PrefKind.Text -> preferences.putString(key, value)
        }
    }

    private val lenient = Json { ignoreUnknownKeys = true }

    private fun rules(json: String): List<Rule> =
        runCatching { lenient.decodeFromString(ListSerializer(Rule.serializer()), json) }.getOrDefault(emptyList())
            .filter { it.word.isNotBlank() && it.sounds.isNotBlank() }

    private fun queue(json: String): List<QueuedEntry> =
        lenient.decodeFromString(ListSerializer(QueuedEntry.serializer()), json)

    @Serializable
    private data class Rule(val word: String, val sounds: String)

    @Serializable
    private data class QueuedEntry(val serverId: String, val bookUuid: String)
}
