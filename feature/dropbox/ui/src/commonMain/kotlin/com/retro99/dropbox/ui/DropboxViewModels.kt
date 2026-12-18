package com.retro99.dropbox.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.dropbox.DropboxConfiguration
import com.retro99.server.dropbox.DropboxConnection
import com.retro99.server.dropbox.DropboxFolder
import com.retro99.server.dropbox.DropboxFolders
import com.retro99.server.dropbox.DropboxPhase
import com.retro99.server.dropbox.DropboxPickerSource
import com.retro99.server.dropbox.DropboxSignIn
import com.retro99.server.dropbox.DropboxSignInResult
import com.retro99.server.dropbox.DropboxStatus
import com.retro99.server.dropbox.DropboxSync
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.Provided

/** What the connect screen shows; one per state of the design's "What Parrot asks". */
enum class DropboxConnectStep { Explain, Waiting, Refused, TimedOut, Offline, Failed, Finishing }

data class DropboxConnectState(val step: DropboxConnectStep = DropboxConnectStep.Explain, val otherAccount: Boolean = false)

@KoinViewModel
class DropboxConnectViewModel(
    @InjectedParam private val reconnectServerId: String?,
    /** Opened from the audio offer's Turn on: a finished sign-in turns sharing on (QA-BUG-0231). */
    @InjectedParam private val forAudio: Boolean,
    @Provided private val signIn: DropboxSignIn,
    @Provided private val sync: DropboxSync,
    @Provided private val preferences: Preferences,
) : ViewModel() {
    private val _state = MutableStateFlow(DropboxConnectState())
    val state: StateFlow<DropboxConnectState> = _state.asStateFlow()

    /** [openUrl] shows Dropbox's page in the browser; [onConnected] gets the server and whether it was a reconnect. */
    fun continueToDropbox(openUrl: (String) -> Unit, onConnected: (String, Boolean) -> Unit, replaceAccount: Boolean = false) {
        _state.value = DropboxConnectState(DropboxConnectStep.Waiting)
        viewModelScope.launch {
            when (val result = signIn.signIn(reconnectServerId, replaceAccount, openUrl)) {
                is DropboxSignInResult.Connected -> { signedIn(result.serverId); onConnected(result.serverId, false) }
                is DropboxSignInResult.Reconnected -> {
                    // The write scope shows only in the refreshed status: after a slow refresh the screen says so and waits for it,
                    // instead of deciding sharing from the old status (QA-BUG-0339).
                    val refresh = sync.refresh(result.serverId)
                    if (!finishesWithin(refresh, refreshWaitMs)) {
                        _state.value = DropboxConnectState(DropboxConnectStep.Finishing)
                        // Finishing has no button: after a minute give up, leave sharing as it was and offer to try again (QA-BUG-0339).
                        if (!finishesWithin(refresh, finishWaitMs)) {
                            _state.value = DropboxConnectState(DropboxConnectStep.Failed)
                            return@launch
                        }
                    }
                    signedIn(result.serverId)
                    onConnected(result.serverId, true)
                }
                DropboxSignInResult.OtherAccount -> _state.value = DropboxConnectState(DropboxConnectStep.Explain, otherAccount = true)
                DropboxSignInResult.Refused -> _state.value = DropboxConnectState(DropboxConnectStep.Refused)
                DropboxSignInResult.TimedOut -> _state.value = DropboxConnectState(DropboxConnectStep.TimedOut)
                DropboxSignInResult.Offline -> _state.value = DropboxConnectState(DropboxConnectStep.Offline)
                DropboxSignInResult.Failed, DropboxSignInResult.Unavailable -> _state.value = DropboxConnectState(DropboxConnectStep.Failed)
                DropboxSignInResult.Cancelled -> _state.value = DropboxConnectState()
            }
        }
    }

    /** Waits in real time (not the screen's clock) for [job] up to [ms]. */
    private suspend fun finishesWithin(job: kotlinx.coroutines.Job, ms: Long) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { withTimeoutOrNull(ms) { job.join() } != null }

    /** Tells the prepared-audio sender a sign-in finished (also a re-consent), so it resumes. */
    private suspend fun signedIn(serverId: String) {
        // A re-consent can finish without the write scope: sharing then stays off, and the offer asks again.
        if (forAudio && sync.status(serverId).canWrite) preferences.putBoolean(PreferencesKey.PreparedAudioDropboxSend, true)
        val next = (preferences.getStringOrNull(PreferencesKey.PreparedAudioDropboxSignIns)?.toLongOrNull() ?: 0L) + 1
        preferences.putString(PreferencesKey.PreparedAudioDropboxSignIns, next.toString())
    }

    /** How long a re-consent waits for the refresh before saying so; a test shortens it. */
    internal var refreshWaitMs = REFRESH_WAIT_MS

    /** How long the Finishing step waits before giving up and showing the try-again state (QA-BUG-0339, round 2). */
    internal var finishWaitMs = FINISH_WAIT_MS

    private companion object {
        const val REFRESH_WAIT_MS = 10_000L
        const val FINISH_WAIT_MS = 60_000L
    }

    fun cancel() = signIn.cancel()
    fun tryAgain() { _state.value = DropboxConnectState() }
    fun dismissOtherAccount() { _state.value = DropboxConnectState() }
}

class DropboxCrumb(val name: String, val path: String)

sealed interface DropboxPickerListing {
    data object Loading : DropboxPickerListing
    class Loaded(val folders: List<DropboxFolder>) : DropboxPickerListing
    data object Failed : DropboxPickerListing
    data object Reconnect : DropboxPickerListing
}

/** [trail] starts empty at the top of the Dropbox. */
data class DropboxPickerState(val trail: List<DropboxCrumb> = emptyList(), val listing: DropboxPickerListing = DropboxPickerListing.Loading) {
    val atTop: Boolean get() = trail.isEmpty()
    val path: String get() = trail.lastOrNull()?.path.orEmpty()

    /** The folder the foot button chooses; null is the whole Dropbox. A row only opens, it never chooses. */
    val choice: DropboxCrumb? get() = trail.lastOrNull()

    fun open(folder: DropboxFolder) = copy(trail = trail + DropboxCrumb(folder.name, folder.path))

    /** Back to the crumb at [index] (-1 is the top of the Dropbox). */
    fun upTo(index: Int) = copy(trail = trail.take(index + 1))
}

@KoinViewModel
class DropboxPickerViewModel(
    @InjectedParam private val serverId: String,
    @Provided private val source: DropboxPickerSource,
    @Provided private val sync: DropboxSync,
) : ViewModel() {
    private val _state = MutableStateFlow(DropboxPickerState())
    val state: StateFlow<DropboxPickerState> = _state.asStateFlow()

    init { load() }

    fun open(folder: DropboxFolder) {
        _state.update { it.open(folder) }
        load()
    }

    /** A tap on a parent in the path: straight to it. */
    fun upTo(index: Int) {
        _state.update { it.upTo(index) }
        load()
    }

    /** One folder up; false at the top, where Back leaves the picker. */
    fun up(): Boolean {
        if (_state.value.atTop) return false
        _state.update { it.copy(trail = it.trail.dropLast(1)) }
        load()
        return true
    }

    fun load() {
        _state.update { it.copy(listing = DropboxPickerListing.Loading) }
        val path = _state.value.path
        viewModelScope.launch {
            val listing = when (val r = source.list(serverId, path)) {
                is DropboxFolders.Loaded -> DropboxPickerListing.Loaded(r.folders)
                DropboxFolders.Reconnect -> DropboxPickerListing.Reconnect
                DropboxFolders.Failed -> DropboxPickerListing.Failed
            }
            if (_state.value.path == path) _state.update { it.copy(listing = listing) }
        }
    }

    /** Uses the folder shown; the scan runs in the background and the shelf shows it. */
    fun choose() {
        val crumb = _state.value.choice
        sync.choose(serverId, crumb?.path.orEmpty(), crumb?.name.orEmpty())
    }
}

data class DropboxServerState(
    val status: DropboxStatus? = null,
    val busyRefreshing: Boolean = false,
    val removed: Boolean = false,
    val sharingOn: Boolean = false,
    val mobileDataOn: Boolean = false,
)

@KoinViewModel
class DropboxServerViewModel(
    @InjectedParam private val serverId: String,
    @Provided private val sync: DropboxSync,
    @Provided private val connection: DropboxConnection,
    @Provided private val preferences: Preferences,
    /** Bound only where prepared audio is sent to Dropbox (Android). */
    @Provided preparedAudio: com.retro99.books.domain.DropboxPreparedAudioAvailability? = null,
) : ViewModel() {
    val senderAvailable: Boolean = preparedAudio != null
    private val _state = MutableStateFlow(DropboxServerState(sharingOn = preferences.getBoolean(PreferencesKey.PreparedAudioDropboxSend, false), mobileDataOn = preferences.getBoolean(PreferencesKey.PreparedAudioDropboxMobileData, false)))
    val state: StateFlow<DropboxServerState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            sync.phases.collect { reload() }
        }
        viewModelScope.launch { reload() }
    }

    private suspend fun reload() {
        val status = sync.status(serverId)
        _state.update { it.copy(status = status, busyRefreshing = status.phase is DropboxPhase.Scanning) }
    }

    fun refresh() { sync.refresh(serverId) }

    /** The switches of Settings > Dropbox > Prepared audio; the sender watches the preferences. */
    fun setSharing(on: Boolean) {
        preferences.putBoolean(PreferencesKey.PreparedAudioDropboxSend, on)
        _state.update { it.copy(sharingOn = on) }
    }

    fun setMobileData(on: Boolean) {
        preferences.putBoolean(PreferencesKey.PreparedAudioDropboxMobileData, on)
        _state.update { it.copy(mobileDataOn = on) }
    }

    fun disconnect() {
        viewModelScope.launch {
            if (disconnectDropbox { connection.disconnect(serverId) }) {
                _state.update { it.copy(removed = true) }
            }
        }
    }
}

class DropboxShelfServer(val serverId: String, val status: DropboxStatus)

data class DropboxShelfState(
    /** False with a blank app key: everything Dropbox stays hidden. */
    val available: Boolean = false,
    val servers: List<DropboxShelfServer> = emptyList(),
) {
    /** The Add menu row and the empty-shelf card: only when Dropbox is on and nothing is connected yet. */
    val canConnect: Boolean get() = available && servers.isEmpty()
}

@KoinViewModel
class DropboxShelfViewModel(
    @Provided private val configuration: DropboxConfiguration,
    @Provided private val registry: ServerRegistry,
    @Provided private val sync: DropboxSync,
) : ViewModel() {
    private val _state = MutableStateFlow(DropboxShelfState(available = configuration.isConfigured))
    val state: StateFlow<DropboxShelfState> = _state.asStateFlow()

    init {
        if (configuration.isConfigured) {
            viewModelScope.launch {
                combine(registry.observeAllServers(), sync.phases) { servers, _ -> servers.filter { it.type == ServerType.Dropbox } }
                    .collect { servers ->
                        _state.value = DropboxShelfState(true, servers.map { DropboxShelfServer(it.id, sync.status(it.id)) })
                    }
            }
        }
    }
}

/** A failed disconnect keeps the screen open; sealed storage already raises its app notice for a refused write. */
internal suspend fun disconnectDropbox(disconnect: suspend () -> Unit): Boolean = try {
    disconnect()
    true
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (_: Exception) {
    // A refused write (SettingsWriteException) and any other failure end the same way: the screen stays open, nothing crashes the app.
    false
}
