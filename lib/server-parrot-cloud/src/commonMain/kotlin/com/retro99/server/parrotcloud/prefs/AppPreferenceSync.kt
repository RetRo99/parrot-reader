package com.retro99.server.parrotcloud.prefs

import co.touchlab.kermit.Logger
import com.retro99.base.book.BookFingerprintId
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.toReaderSettingsMutation
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.server.api.AddressSalt
import com.retro99.server.api.SyncedDefinitions
import com.retro99.server.api.SyncedDefinitionSnapshot
import com.retro99.server.parrotcloud.ParrotCloudReaderSettingsSync
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Preferences in Parrot Cloud (audit items 19, 20, 21, 27). Each synced preference has a mirror row `pref_...` in the
 * reader-settings table, so the outbox, the server revision and the conflict rule are the reader settings' own: per
 * key, the last write wins and an offline edit waits in the outbox.
 *
 * Only the profile that is linked to the account syncs. On the first pass of a profile and account, the pull comes
 * first and takes the account's values; nothing is pushed until that pull finished
 * ([PreferencesKey.AppPreferenceSyncStarted]), so a fresh phone's defaults never overwrite what the account holds.
 *
 * Some synced values are one per phone, not per profile (the theme, the pronunciation lists: [AppPreferenceSyncPolicy.deviceWide]).
 * For those a small local record ([Provenance]) says which profile set each one last and whether by an edit here or by
 * a pull from an account. A value goes to an account only when that account's profile owns it; a value another
 * profile set is shown but never sent, and nothing is cleared on a switch. When a profile's value is replaced by
 * another's, its own last value is kept in the record and comes back when that profile is active again.
 *
 * [reconcile] turns this phone's edits into rows (a removed preference becomes a "removed" row); [applyRemote] writes
 * a pulled value into Preferences. Both run under one lock, so a pull and an edit never race into a wrong "removed".
 *
 * Definitions (a server, the Ask service, a favorite) have owners with locks of their own, and a sync pass holds the profile's
 * database session for its whole length. So a pass never calls an owner (QA-BUG-0616): it only writes rows and
 * notes each pulled definition row before the row is written ([unapplied]). [reconcileAfterChange], outside any pass, gives the
 * noted rows to their owners and queues this phone's own definitions. While noted a row is the account's newer word, never an
 * edit of this phone: no reconcile answers it, and it stays noted until its owner took it. So an apply that is cancelled or
 * fails cannot leave "the row says removed, the phone still holds it", which used to be pushed back as an add (QA-BUG-0614).
 */
@Single
class AppPreferenceSync(
    @Provided private val preferences: Preferences,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val profileLinks: CloudProfileLinkRepository,
    @Provided private val libraryBooksDatabase: LibraryBooksDatabase,
    @Provided private val readerSettingsDatabase: ReaderSettingsDatabase,
    private val readerSettingsSync: ParrotCloudReaderSettingsSync,
    @Provided private val definitions: List<SyncedDefinitions>,
    @Provided private val session: ProfileDatabaseSession,
    private val dropbox: com.retro99.server.parrotcloud.DropboxBookCheck,
) {
    /** What this build syncs. Tests set an older build's classification to see how it meets rows of a newer one (QA-BUG-0588). */
    internal var treatment: Map<String, PrefTreatment> = AppPreferenceSyncPolicy.treatment

    private val lock = Mutex()

    /** One [reconcileAfterChange] at a time. Taken before every other lock, never inside one and never by a sync pass. */
    private val settling = Mutex()
    private val owedSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A sync pass left work only [reconcileAfterChange] does: the initializer runs it on every value. */
    val owed: Flow<Unit> get() = owedSignal

    /** Asks for a [reconcileAfterChange]: after a pass that noted rows or finished a first pull, and to try a failed one again. */
    fun owe() {
        owedSignal.tryEmit(Unit)
    }
    private val log = Logger.withTag("AppPreferenceSync")
    private val json = Json { ignoreUnknownKeys = true }

    /** The sync pass's call, after its pull caught up: marks the first pull done, then queues this phone's edits (definitions: [reconcileAfterChange]). */
    suspend fun reconcile(cloudUserId: String) = lock.withLock {
        val record = enter()
        if (profileLinks.getForLocalProfile(record.profile)?.cloudUserId != cloudUserId) return@withLock
        val first = !started(record.profile, cloudUserId)
        preferences.putBoolean(PreferencesKey.AppPreferenceSyncStarted(record.profile, cloudUserId), true)
        reconcileLocked(record, cloudUserId, held = null)
        // After a first pull this phone's own definitions are due; a noted row is due until its owner has it.
        if (first || unapplied(record.profile).isNotEmpty()) owe()
    }

    /**
     * The initializer's call: half a second after a local change, at app start, and after a pass that left work ([owed]). Never
     * called from a sync pass, a database session or under another lock. Gives the pulled definition rows to their owners, then
     * queues edits for the linked profile once its first pull finished (before that it only notes whose they are).
     * The owners are called and read outside [lock]: removing a catalogue holds the registry's lock while it waits for the
     * database session, which a pass holds while it waits for [lock] (QA-BUG-0616).
     * False: a row could not be given to its owner. It stays noted and is not answered; the caller tries again.
     */
    suspend fun reconcileAfterChange(): Boolean = settling.withLock {
        val profile = lock.withLock { enter().profile }
        val link = profileLinks.getForLocalProfile(profile) ?: return true
        // No salt of this account yet: no definition row can be named, and an owner's empty answer would look like removals. Preferences
        // still sync; the definitions wait, and false asks the initializer to come back once the salt is fetched.
        if (definitions.isNotEmpty() && AddressSalt.read(preferences, link.cloudUserId) == null) {
            lock.withLock {
                val record = enter()
                if (record.profile == profile && started(profile, link.cloudUserId)) reconcileLocked(record, link.cloudUserId, held = null)
            }
            return false
        }
        markAccepted(profile, link.cloudUserId)
        val done = applyOwed(profile)
        val held = heldBy(profile) ?: return false
        lock.withLock {
            val record = enter()
            if (record.profile == profile && started(profile, link.cloudUserId)) reconcileLocked(record, link.cloudUserId, held)
        }
        done
    }

    /** What the owners hold for [profile], read outside [lock]. Null: another profile is active or became active, so it is not [profile]'s. */
    private suspend fun heldBy(profile: String): SyncedDefinitionSnapshot? {
        if (userRegistry.getActiveProfileIdOrDefault() != profile) return null
        val snapshots = definitions.map { it.snapshot() }
        val held = SyncedDefinitionSnapshot(
            values = snapshots.flatMap { it.values.entries }.associate { it.key to it.value },
            withheld = snapshots.flatMapTo(mutableSetOf()) { it.withheld },
        )
        return held.takeIf { userRegistry.getActiveProfileIdOrDefault() == profile }
    }

    /**
     * Tells each owner which of its rows the account holds (a row with a revision: this phone's push was accepted, or it came from the account),
     * before pulled rows are given out: a new setup stays "new" until then, so a push that failed never hides it from another phone's row.
     * That never clears an edit mark: the mark clears only on the server's word, the pushes it accepted ([ParrotCloudReaderSettingsSync.takeAccepted])
     * given to the owners as [SyncedDefinitions.pushConfirmed], and on a pulled row of the setup's own with the same values. No local row is read for it.
     */
    private suspend fun markAccepted(profile: String, cloudUserId: String) {
        if (userRegistry.getActiveProfileIdOrDefault() != profile) return
        val confirmed = readerSettingsSync.takeAccepted(cloudUserId).values.mapNotNull { AppPreferenceSyncPolicy.decodeRow(it) }
            .filter { (name, value) -> value != null && AppPreferenceSyncPolicy.isDefinitionName(name) }.associate { it.first to it.second!! }
        for (owner in definitions) owner.pushConfirmed(confirmed.filterKeys { owner.owns(it) })
        val held = lock.withLock {
            if (userRegistry.getActiveProfileIdOrDefault() != profile) return
            prefRows().filter { it.remoteRevision != null }.mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.value) }
                .filter { (name, value) -> value != null && AppPreferenceSyncPolicy.isDefinitionName(name) }.associate { it.first to it.second!! }
        }
        if (held.isEmpty()) return
        for (owner in definitions) owner.pushAccepted(held.keys.filterTo(mutableSetOf()) { owner.owns(it) }, held)
    }

    private class Owed(val name: String, val value: String?, val base: Int?)

    /** Inside a sync pass, read only the owners' non-blocking definition identities. */
    suspend fun withheldDefinitionNames(profile: String): Set<String> {
        if (userRegistry.getActiveProfileIdOrDefault() != profile) throw CancellationException("The sync profile changed")
        val withheld = definitions.flatMapTo(mutableSetOf()) { it.withheldNamesForPush() }
        if (userRegistry.getActiveProfileIdOrDefault() != profile) throw CancellationException("The sync profile changed")
        return withheld
    }

    /**
     * Gives each noted row, as this phone's rows have it now, to its owner, and a favorite that waits for its book
     * ([SyncedDefinitions.waitsForBook]: a row this phone never held or took) again. Per row, three values decide: what the row
     * was before the pull (the note's base: what the owner held when this phone last synced it), the pulled value, and what the
     * owner holds now. Held unchanged, or already the pulled value: the owner takes the row. Changed here since (typed in the
     * last half second, added before a first pull, edited while an apply kept failing): this phone's edit stays and the next
     * reconcile sends it over the account's row. False: a row is still noted.
     */
    private suspend fun applyOwed(profile: String): Boolean {
        val (noted, owed) = lock.withLock {
            if (userRegistry.getActiveProfileIdOrDefault() != profile) return false
            val notes = unapplied(profile)
            val held = seen(profile)
            val rows = prefRows().mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.value) }
            notes to rows.mapNotNull { (name, value) ->
                when {
                    name in notes -> Owed(name, value, notes[name])
                    value != null && name !in held && owner(name)?.waitsForBook == true && owner(name)?.accepts(name, value) == true -> Owed(name, value, null)
                    else -> null
                }
            }
        }
        if (noted.isEmpty() && owed.isEmpty()) return true
        // A running sync pass ends first: an owner that needs the database session would hold its own lock for the rest of the pass.
        if (noted.isNotEmpty()) {
            try {
                session.withProfile(profile) { }
            } catch (notActive: IllegalStateException) {
                return false
            }
        }
        val local = heldBy(profile) ?: return false
        val taken = mutableMapOf<String, Boolean>()
        val kept = mutableSetOf<String>()
        try {
            for (row in owed) {
                val owner = owner(row.name) ?: continue
                if (userRegistry.getActiveProfileIdOrDefault() != profile) break
                val withheld = row.name in local.withheld
                // A live row of a withheld name goes to its owner: a setup that left its row may join it (QA-BUG-3457). The owner holds nothing for it, so there is no local edit to keep.
                if (withheld && row.value == null) {
                    // The owner has no safe target for this removal. Acknowledge it without taking it.
                    taken[row.name] = false
                    continue
                }
                if (!withheld && row.base != null && hash(local.values[row.name]) != row.base && local.values[row.name] != row.value) {
                    log.i { "definition ${row.name} was changed here since its last sync: kept over the pulled row" }
                    kept += row.name
                    continue
                }
                try {
                    // Checked again by the owner at the write: what it holds may have been saved since `local` was read.
                    if (!owner.applyIfHeld(row.name, row.value, local.values[row.name])) {
                        log.i { "definition ${row.name} was changed here while the pulled row was on its way: kept over it" }
                        kept += row.name
                        continue
                    }
                    // Held only if the owner kept it: a local-only value or an id that is no book here is left alone and never answered with a removal.
                    taken[row.name] = row.value != null && owner.holds(row.name)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    log.w(failure) { "definition ${row.name} was not applied" }
                }
            }
        } finally {
            // Also when cancelled: what was applied is booked, the rest stays noted.
            withContext(NonCancellable) {
                lock.withLock {
                    if (userRegistry.getActiveProfileIdOrDefault() != profile) return@withLock
                    val rows = prefRows().mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.value) }.toMap()
                    val notes = unapplied(profile).toMutableMap()
                    val held = seen(profile).toMutableSet()
                    for (row in owed) {
                        val holds = taken[row.name]
                        // Failed, cancelled or not reached: still noted.
                        if (holds == null && row.name !in kept && owner(row.name) != null) continue
                        if (holds == true) held += row.name else if (holds == false) held -= row.name
                        if (rows.containsKey(row.name) && rows[row.name] == row.value) notes -= row.name
                        // A pass pulled a newer row of the name meanwhile: still owed, on top of what the owner took just now.
                        else if (holds != null && row.name in notes) notes[row.name] = hash(row.value)
                    }
                    // A noted name with no row: the pass ended before the row was written, and the pull brings it again.
                    notes.keys.retainAll(rows.keys)
                    saveSeen(profile, held)
                    saveUnapplied(profile, notes)
                }
            }
        }
        return lock.withLock { unapplied(profile).isEmpty() }
    }

    /** At app start and after a switch of profile: see [enter]. Queues nothing. */
    suspend fun restoreProfile() = lock.withLock { enter(); Unit }

    private fun owner(name: String): SyncedDefinitions? = definitions.firstOrNull { it.owns(name) }

    /** A name of a definition kind that no registered owner takes (a build without it): left alone, never answered. */
    private fun known(name: String) = AppPreferenceSyncPolicy.knows(name, treatment) && (!AppPreferenceSyncPolicy.isDefinitionName(name) || owner(name) != null)

    /** The definition names this phone has held or taken, per profile: only what it had can be answered with a removal. */
    private fun seenKey(profile: String) = PreferencesKey.Named("SyncedDefinitionsSeen:$profile")

    private fun seen(profile: String): Set<String> = lines(seenKey(profile)).toSet()

    private fun saveSeen(profile: String, names: Set<String>) {
        if (names != seen(profile)) preferences.putString(seenKey(profile), names.joinToString("\n"))
    }

    /**
     * The pulled definition rows this phone noted and whose owner has not taken them yet, per profile (see the class comment):
     * name -> the hash of the row's value before the pull (null in a note of an older build: then the owner takes the row).
     */
    private fun unappliedKey(profile: String) = PreferencesKey.Named("SyncedDefinitionsUnapplied:$profile")

    private fun unapplied(profile: String): Map<String, Int?> =
        lines(unappliedKey(profile)).associate { it.substringBefore('\t') to it.substringAfter('\t', "").toIntOrNull() }

    private fun saveUnapplied(profile: String, notes: Map<String, Int?>) {
        if (notes != unapplied(profile)) {
            preferences.putString(unappliedKey(profile), notes.entries.joinToString("\n") { (name, base) -> if (base == null) name else "$name\t$base" })
        }
    }

    private fun lines(key: PreferencesKey): List<String> = preferences.getStringOrNull(key)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    private fun started(profile: String, cloudUserId: String) =
        preferences.getBoolean(PreferencesKey.AppPreferenceSyncStarted(profile, cloudUserId))

    private fun hash(value: String?) = (value ?: "\u0000").hashCode()

    /**
     * The record, brought up to date; every entry point starts here. A device-wide value that changed since the last
     * look is an edit of the profile that was active then (not of whoever is active when a debounce ends). When
     * another profile is active by now, the one that was left keeps its values in the record and the new one gets its
     * own last values back, then its account's rows for the keys it does not own.
     * shortcut: an edit made in the instant between a switch and this call counts for the profile that was left; exact attribution needs the value in Preferences.changes.
     * A deleted profile's kept values are dropped here (QA-BUG-0544).
     */
    private suspend fun enter(): Provenance {
        val active = userRegistry.getActiveProfileIdOrDefault()
        val stored = preferences.getStringOrNull(PreferencesKey.AppPreferenceSyncProvenance)
            ?.let { runCatching { json.decodeFromString(Provenance.serializer(), it) }.getOrNull() }
        val now = AppPreferenceSyncPolicy.deviceWide(preferences)
        var record = stored ?: Provenance(active)
        val edited = (now.keys + record.keys.keys).filter { record.keys[it]?.hash != hash(now[it]) }
        if (edited.isNotEmpty()) record = record.copy(keys = record.keys + edited.associateWith { Owner(record.profile, null, hash(now[it])) })
        if (record.profile != active) record = switch(record, active, now)
        if (record.kept.isNotEmpty()) {
            // An empty list means the profiles are not readable (or none exist yet): prune nothing then.
            val live = userRegistry.getAllProfiles().mapTo(mutableSetOf()) { it.id }
            if (live.isNotEmpty() && record.kept.keys.any { it !in live }) record = record.copy(kept = record.kept.filterKeys { it in live })
        }
        if (record != stored) save(record)
        // QA-BUG-3504: the accepted answers of an account that is no longer the active profile's (switched away, signed out) are not kept.
        readerSettingsSync.retainAccepted(profileLinks.getForLocalProfile(record.profile)?.cloudUserId)
        return record
    }

    private suspend fun switch(record: Provenance, to: String, now: Map<String, String>): Provenance {
        val from = record.profile
        val kept = record.kept + (from to record.keys.filterValues { it.profile == from }.mapValues { (key, owner) -> Kept(now[key], owner.account) })
        val keys = record.keys.toMutableMap()
        kept[to]?.forEach { (key, mine) ->
            if (keys[key]?.profile == to) return@forEach
            AppPreferenceSyncPolicy.restore(preferences, key, mine.value)
            keys[key] = Owner(to, mine.account, hash(mine.value))
        }
        val next = Provenance(to, keys, kept)
        // Saved before the next suspension: a kill or an error below must not leave the restored values booked to the profile that was left.
        save(next)
        val link = profileLinks.getForLocalProfile(to) ?: return next
        if (!started(to, link.cloudUserId)) return next
        val rows = prefRows().mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.value) }.filter { (name, value) ->
            AppPreferenceSyncPolicy.accepts(name, value, treatment) && AppPreferenceSyncPolicy.deviceWideKey(name)?.let { keys[it]?.profile != to } == true
        }
        // The profile (and its database) changed again while reading: those rows may be another profile's.
        if (userRegistry.getActiveProfileIdOrDefault() != to) return next
        return applyPulled(next, link.cloudUserId, rows).also { save(it) }
    }

    /** Writes pulled values into Preferences; the device-wide ones among them are this profile's now, from [cloudUserId]. */
    private suspend fun applyPulled(record: Provenance, cloudUserId: String, pulledItems: List<Pair<String, String?>>): Provenance {
        val items = keepLocalHardcoverTitles(
            AppPreferenceSyncPolicy.withoutLegacyQueue(pulledItems, prefRows().mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.value)?.first }),
        )
        AppPreferenceSyncPolicy.applyAll(preferences, record.profile, items) { key -> record.keys[key]?.profile != record.profile }
        val touched = items.mapNotNullTo(mutableSetOf()) { AppPreferenceSyncPolicy.deviceWideKey(it.first) }
        if (touched.isEmpty()) return record
        val now = AppPreferenceSyncPolicy.deviceWide(preferences)
        return record.copy(keys = record.keys + touched.associateWith { Owner(record.profile, cloudUserId, hash(now[it])) })
    }

    /**
     * A Dropbox book's Hardcover match goes without its title (QA-BUG-0561), so a pulled one (the echo of this phone's own push too)
     * has an empty title: this phone keeps its own. Asked only for a match whose title came back empty.
     */
    private suspend fun keepLocalHardcoverTitles(items: List<Pair<String, String?>>): List<Pair<String, String?>> = items.map { (name, value) ->
        val bookId = AppPreferenceSyncPolicy.bookIdOf(name)
        if (value == null || bookId == null) return@map name to value
        val local = preferences.getStringOrNull(PreferencesKey.HardcoverLink(bookId))
        val kept = AppPreferenceSyncPolicy.withLocalHardcoverTitle(name, value, local)
        name to if (kept != value && dropbox.isDropbox(bookId)) kept else value
    }

    private fun save(record: Provenance) =
        preferences.putString(PreferencesKey.AppPreferenceSyncProvenance, json.encodeToString(Provenance.serializer(), record))

    private suspend fun prefRows() =
        readerSettingsDatabase.getAll().filter { it.key.startsWith(AppPreferenceSyncPolicy.ROW_PREFIX) && it.deletedAt == null }

    /** [held]: what the owners hold now, read outside the lock; null in a sync pass, which leaves every definition row as it is. */
    private suspend fun reconcileLocked(record: Provenance, cloudUserId: String, held: SyncedDefinitionSnapshot?) {
        val profile = record.profile
        val allPreferenceRows = readerSettingsDatabase.getAll().filter { it.key.startsWith(AppPreferenceSyncPolicy.ROW_PREFIX) }
        val rows = allPreferenceRows.filter { it.deletedAt == null }
        val discarded = allPreferenceRows.filter { it.deletedAt != null }.associateBy { it.key }
        // Books come from the library, not from the keys that exist now: a removed key must still be known as a Parrot Cloud book's.
        val bookIds = AppPreferenceSyncPolicy.bookIds(preferences.keyNames(), profile) +
            rows.mapNotNull { row -> AppPreferenceSyncPolicy.decodeRow(row.value)?.first?.let(AppPreferenceSyncPolicy::bookIdOf) }
        val library = bookIds.associateWith { libraryBooksDatabase.getLibraryBookById(it) }
        val cloudBooks = library.filterValues { it != null && it.remoteRevision != null && it.deletedAt == null }.keys
        // The account removed the book: its per-book rows go too. A book only deleted from this phone has no library row, so its rows stay for the other phones.
        val removedBooks = library.filterValues { it?.deletedAt != null }.keys
        // A device book whose id is its file's fingerprint has the same id on every phone of the account: its Hardcover match travels too.
        // Only an id made in this account's namespace counts: a profile-namespace id (made before sign-in) would be an orphan row on another phone (QA-BUG-0590).
        val accountNamespace = BookFingerprintId.accountNamespace(cloudUserId)
        val fingerprintBooks = library.filterValues { book ->
            val algorithm = book?.sourceContentHashAlgorithm
            val hash = book?.sourceContentHash
            book != null && book.remoteRevision == null && book.deletedAt == null && algorithm != null && hash != null &&
                book.libraryBookId == BookFingerprintId.bookIdFor(accountNamespace, algorithm, hash)
        }.keys
        val (preferenceValues, preferenceTooLarge) = AppPreferenceSyncPolicy.collect(preferences, profile, cloudBooks, treatment, fingerprintBooks)
        val (heldFits, heldTooLarge) = held?.values.orEmpty().entries.partition { (name, value) -> AppPreferenceSyncPolicy.fits(name, value) }
        // The Hardcover match holds Hardcover's title for the book: a Dropbox book's (or its twin's) never leaves (QA-BUG-0561).
        // Its ids and page count still go: the person linked the book on purpose. Asked only for a book with a match.
        val allDesired = (preferenceValues + heldFits.associate { it.key to it.value }).mapValues { (name, value) ->
            val bookId = AppPreferenceSyncPolicy.bookIdOf(name)
            if (bookId != null && AppPreferenceSyncPolicy.withoutHardcoverTitle(name, value) != value && dropbox.isDropbox(bookId)) {
                AppPreferenceSyncPolicy.withoutHardcoverTitle(name, value)
            } else {
                value
            }
        }
        // A series rule is keyed by the series name, which a Dropbox book's own metadata gives (QA-BUG-0561): its rows are never pushed, and one already on the
        // account is removed (a series that also holds a Parrot Cloud book loses its sync too). Book and all-books rules go.
        val dropboxSeries = dropboxSeriesKeys()
        val withheld = allDesired.keys.filterTo(mutableSetOf()) { AppPreferenceSyncPolicy.pronScopeOf(it)?.let { scope -> scope in dropboxSeries } == true }
        val withheldDefinitions = held?.withheld.orEmpty()
        val desired = allDesired - withheld - withheldDefinitions
        val tooLarge = preferenceTooLarge + heldTooLarge.map { it.key }
        // The profile (and its database) changed while reading: the two halves do not match, so write nothing.
        if (userRegistry.getActiveProfileIdOrDefault() != profile) return
        // A definition is answered with a removal only if this phone held it (or took it) before: a row it never had is not its to remove.
        val hadBefore = seen(profile)
        if (held != null) saveSeen(profile, hadBefore + held.values.keys)
        // Pulled and not yet with its owner: the account's newer word, not this phone's edit. Neither pushed over nor removed.
        val notYetApplied = unapplied(profile).keys
        val current = rows.mapNotNull { row -> AppPreferenceSyncPolicy.decodeRow(row.value)?.let { (name, value) -> name to (row to value) } }.toMap()
        // Too large for one push: the account keeps its last row (no removal), and the phone keeps the value.
        if (tooLarge.isNotEmpty()) log.w { "preferences: ${tooLarge.size} value(s) over the server's ${AppPreferenceSyncPolicy.MAX_MUTATION_BYTES} bytes stay on this phone: ${tooLarge.joinToString()}" }
        // A device-wide value (or its removal) goes to this account only when this profile set it, by an edit or a pull from this same account.
        fun mine(name: String): Boolean {
            val owner = record.keys[AppPreferenceSyncPolicy.deviceWideKey(name) ?: return true] ?: return false
            return owner.profile == profile && (owner.account == null || owner.account == cloudUserId)
        }
        val mutations = buildList {
            for ((name, value) in desired) {
                val existing = current[name]
                if (existing != null && existing.second == value || !mine(name) || name in notYetApplied) continue
                val revision = existing?.first?.remoteRevision ?: discarded[AppPreferenceSyncPolicy.rowKey(name)]?.remoteRevision
                if (AppPreferenceSyncPolicy.isDefinitionName(name)) log.d { "definition row pushed: $name, JSON keys ${definitionKeys(value)} (never the values)" }
                add(row(name, value, revision).toReaderSettingsMutation(cloudUserId))
            }
            for ((name, existing) in current) {
                // A row of a newer build (unknown name), one already "removed", a value too large to send, a value another
                // profile set and a per-book row of a book this phone does not (yet) know as a Parrot Cloud book stay as they are.
                // A per-book row is removed when this phone dropped the choice of a Parrot Cloud book, or the account lost the book.
                if (name in desired || name in tooLarge || name in withheldDefinitions || existing.second == null || !known(name) || !mine(name) || name in notYetApplied) continue
                if (AppPreferenceSyncPolicy.isDefinitionName(name) && (held == null || name !in hadBefore)) continue
                val book = AppPreferenceSyncPolicy.bookIdOf(name)
                if (book != null && book !in AppPreferenceSyncPolicy.syncedBooksFor(name, cloudBooks, fingerprintBooks) && book !in removedBooks) continue
                add(row(name, null, existing.first.remoteRevision).toReaderSettingsMutation(cloudUserId))
            }
        }
        if (mutations.isNotEmpty()) log.i { "preferences: ${mutations.size} queued (${desired.size} synced here, ${rows.size} rows)" }
        if (mutations.isNotEmpty()) readerSettingsDatabase.upsertSettingsWithMutations(mutations)
    }

    /** The keys of a definition row's JSON, for the debug log: a pushed server row must show no `url` or `baseUrl`. */
    private fun definitionKeys(value: String): String =
        runCatching { (Json.parseToJsonElement(value) as JsonObject).keys.sorted().joinToString() }.getOrDefault("unreadable")

    /** The series keys (`series:<name>`) that a Dropbox book (or its twin) is known to belong to on this phone. */
    private suspend fun dropboxSeriesKeys(): Set<String> {
        val prefix = PreferencesKey.PronunciationSeries("").name
        return preferences.keyNames().filter { it.startsWith(prefix) && dropbox.isDropbox(it.removePrefix(prefix)) }
            .flatMapTo(mutableSetOf()) { preferences.getStringOrNull(PreferencesKey.Named(it)).orEmpty().lines() }
    }

    /** A pulled `pref_...` row: [applyRemoteBatch] of one. */
    suspend fun applyRemote(payload: JsonElement, revision: Long, cloudUserId: String) =
        applyRemoteBatch(listOf(payload to revision), cloudUserId)

    /**
     * The pulled `pref_...` rows of one pull page. Before the first pull finished they are taken as the account has
     * them; after, they go through the reader settings rule (a value this phone still has queued wins). Then each
     * accepted value is written into Preferences. One reconcile, one table read and one write for the whole page.
     */
    suspend fun applyRemoteBatch(rows: List<Pair<JsonElement, Long>>, cloudUserId: String) = lock.withLock {
        val record = enter()
        val profile = record.profile
        if (profileLinks.getForLocalProfile(profile)?.cloudUserId != cloudUserId) return@withLock
        val accepted = rows.mapNotNull { (payload, revision) ->
            val key = (payload as? JsonObject)?.get("setting_key")?.let { it as? JsonPrimitive }?.contentOrNull
            val encoded = (payload as? JsonObject)?.get("value")?.let { it as? JsonPrimitive }?.takeIf { it.isString }?.content
            val decoded = encoded?.let(AppPreferenceSyncPolicy::decodeText)
            // A name this build does not know (UsageDataSharing among them), or a value it cannot take, is not stored at all: it must not be sent back as "removed".
            if (key == null || decoded == null || !AppPreferenceSyncPolicy.accepts(decoded.first, decoded.second, treatment) || !ownerAccepts(decoded)) null
            else Pulled(payload, revision, key, decoded)
        }
        if (accepted.isEmpty()) return@withLock
        // This phone's own edits first, so a pull never overwrites one the row does not know yet. Not on the first
        // pull: then everything local that is not a row yet is a default, not an edit.
        if (started(profile, cloudUserId)) reconcileLocked(record, cloudUserId, held = null)
        // Noted before the rows are written: from here until its owner has it, a pulled definition is never read as an edit made here.
        // A name already noted keeps its base: its owner has not taken the earlier row either.
        val notedBefore = unapplied(profile)
        val pulledDefinitions = accepted.map { it.decoded.first }.filterTo(mutableSetOf()) { AppPreferenceSyncPolicy.isDefinitionName(it) && it !in notedBefore }
        if (pulledDefinitions.isNotEmpty()) {
            val before = prefRows().mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.value) }.toMap()
            saveUnapplied(profile, notedBefore + pulledDefinitions.associateWith { hash(before[it]) })
        }
        readerSettingsSync.applyRemoteBatch(accepted.map { it.payload to it.revision }, cloudUserId) {
            if (accepted.any { AppPreferenceSyncPolicy.isDefinitionName(it.decoded.first) }) withheldDefinitionNames(profile)
            else emptySet()
        }
        val table = readerSettingsDatabase.getAll().associateBy { it.key }
        // Not taken when a queued local value kept the row (or replaced it just now): then the row is not the pulled one.
        val taken = accepted.filter { p -> table[p.key]?.let { it.remoteRevision == p.revision && AppPreferenceSyncPolicy.decodeRow(it.value) == p.decoded } == true }
        saveUnapplied(profile, unapplied(profile) - (pulledDefinitions - taken.mapTo(mutableSetOf()) { it.decoded.first }))
        if (unapplied(profile).isNotEmpty()) owe()
        if (userRegistry.getActiveProfileIdOrDefault() != profile) return@withLock
        // Preferences only: a definition row goes to its owner in reconcileAfterChange, never from inside a pass.
        val after = applyPulled(record, cloudUserId, taken.map { it.decoded })
        if (after != record) save(after)
    }

    private fun ownerAccepts(row: Pair<String, String?>): Boolean {
        val (name, value) = row
        if (!AppPreferenceSyncPolicy.isDefinitionName(name)) return true
        val owner = owner(name) ?: return false
        return value == null || owner.accepts(name, value)
    }

    private class Pulled(val payload: JsonElement, val revision: Long, val key: String, val decoded: Pair<String, String?>)

    private fun row(name: String, value: String?, revision: Long?) = ReaderSettingsEntity(
        key = AppPreferenceSyncPolicy.rowKey(name),
        value = AppPreferenceSyncPolicy.encodeRow(name, value),
        remoteRevision = revision,
        deletedAt = null,
    )
}

/**
 * Who set this phone's device-wide synced values. [profile]: the profile they were last looked at under. [keys]: per
 * stored key, its owner. [kept]: per profile, the last values of the keys it owned when it was left.
 */
@Serializable
internal data class Provenance(
    val profile: String,
    val keys: Map<String, Owner> = emptyMap(),
    val kept: Map<String, Map<String, Kept>> = emptyMap(),
)

/** [profile] set the value last; [account]: the Parrot Cloud account it was pulled from, null for an edit on this phone. [hash] notices the next edit. */
@Serializable
internal data class Owner(val profile: String, val account: String? = null, val hash: Int)

/** A profile's own value of a key (null: it had none) and the account it came from, as in [Owner]. */
@Serializable
internal data class Kept(val value: String? = null, val account: String? = null)
