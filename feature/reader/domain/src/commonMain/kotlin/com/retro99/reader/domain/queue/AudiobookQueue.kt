package com.retro99.reader.domain.queue

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.decodeStoredObject
import com.retro99.preferences.api.putObject
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import com.retro99.user.api.UserRegistry
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Whose queue is in use: each profile on the device has its own. */
interface QueueProfile {
    fun current(): String
    fun changes(): Flow<String>
}

/** The active user profile; no profile at all uses the default one. */
@Single(binds = [QueueProfile::class])
class ActiveUserQueueProfile(@Provided private val users: UserRegistry) : QueueProfile {
    override fun current(): String = users.getActiveProfileIdOrDefault()
    override fun changes(): Flow<String> = users.observeActiveProfile().map { it?.id ?: UserRegistry.DEFAULT_USER_ID }.distinctUntilChanged()
}

/** A profile that is set by hand, for a test or a screen with no profiles. */
class FixedQueueProfile(initial: String = UserRegistry.DEFAULT_USER_ID) : QueueProfile {
    val id = MutableStateFlow(initial)
    override fun current(): String = id.value
    override fun changes(): Flow<String> = id
}

/** One audiobook waiting in the Up next queue. */
@Serializable
data class QueuedAudiobook(val serverId: String, val bookUuid: String)

/**
 * The audiobook Up next queue: books that start one after another when the playing one ends.
 * It lives in this device's preferences, so it survives a restart, and holds a book once.
 */
@Single
class AudiobookQueue(
    @Provided private val preferences: Preferences,
    @Provided private val profile: QueueProfile,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    @Volatile private var profileId: String = profile.current()
    @Volatile private var lastWritten: String? = preferences.getStringOrNull(PreferencesKey.AudiobookQueue(profileId))
    // One lock for every read-modify-write of state, the store and lastWritten, so the collector never
    // sees a save half done or replaces a newer state with an older stored list.
    private val lock = SynchronizedObject()
    private val state = MutableStateFlow(load())
    val entries: StateFlow<List<QueuedAudiobook>> = state.asStateFlow()

    init {
        // Another profile has its own queue: show it, and keep this one stored under its own key.
        profile.changes().onEach { id ->
            synchronized(lock) {
                if (id != profileId) {
                    profileId = id
                    lastWritten = preferences.getStringOrNull(PreferencesKey.AudiobookQueue(id))
                    state.value = load()
                }
            }
        }.launchIn(scope)
        // The queue also changes when Parrot Cloud brings this profile's queue from another phone.
        preferences.changes.filter { it == PreferencesKey.AudiobookQueue(profileId).name }.onEach {
            // This queue's own saves are not news: only a stored value it did not write itself is.
            synchronized(lock) {
                val raw = preferences.getStringOrNull(PreferencesKey.AudiobookQueue(profileId))
                if (raw != lastWritten) {
                    lastWritten = raw
                    state.value = decode(raw)
                }
            }
        }.launchIn(scope)
    }

    /** [book] goes to the front, or stays out of the queue when it is the one playing. */
    fun playNext(book: QueuedAudiobook, playing: QueuedAudiobook? = null) = change {
        if (book == playing) it else listOf(book) + it.filter { entry -> entry != book }
    }

    /** [book] goes to the end; one already queued keeps its place. */
    fun add(book: QueuedAudiobook, playing: QueuedAudiobook? = null) = change {
        if (book == playing || book in it) it else it + book
    }

    fun remove(book: QueuedAudiobook) = change { it - book }

    /** Moves the book at [from] to [to]; places outside the queue change nothing. */
    fun move(from: Int, to: Int) = change {
        if (from !in it.indices || to !in it.indices || from == to) return@change it
        it.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun clear() = change { emptyList() }

    /** Drops every queued book of these servers (removed, or signed out). */
    fun removeServers(serverIds: Set<String>) = change { list -> list.filter { it.serverId !in serverIds } }

    /** Puts the queue back as it was (an undo). */
    fun restore(books: List<QueuedAudiobook>) = change { books.distinct() }

    private fun change(edit: (List<QueuedAudiobook>) -> List<QueuedAudiobook>) = synchronized(lock) {
        val before = state.value
        val after = state.updateAndGet(edit)
        if (after != before) save(after)
    }

    private fun <T> MutableStateFlow<T>.updateAndGet(edit: (T) -> T): T {
        var result = value
        update { current -> edit(current).also { result = it } }
        return result
    }

    private fun save(list: List<QueuedAudiobook>) {
        // A full or broken store must not stop the queue working until the app closes.
        runCatching {
            preferences.putObject(PreferencesKey.AudiobookQueue(profileId), list)
            lastWritten = preferences.getStringOrNull(PreferencesKey.AudiobookQueue(profileId))
        }
    }

    private fun load(): List<QueuedAudiobook> = decode(preferences.getStringOrNull(PreferencesKey.AudiobookQueue(profileId)))

    private fun decode(raw: String?): List<QueuedAudiobook> =
        (decodeStoredObject<List<QueuedAudiobook>>(raw) ?: emptyList()).distinct()

    companion object {
        /** Removes the stored queues of deleted profiles. */
        fun forgetProfiles(preferences: Preferences, profileIds: Set<String>) {
            profileIds.forEach { runCatching { preferences.remove(PreferencesKey.AudiobookQueue(it)) } }
        }
    }
}
