package com.retro99.reader.ui.tts

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** The two switches for sending prepared audio to Dropbox, kept on this device. Both are off until the user turns them on. */
internal class PreferencesDropboxSendSettings(private val preferences: Preferences) : PreparedChapterDropboxSettings {
    override val sendEnabled: Boolean get() = preferences.getBoolean(PreferencesKey.PreparedAudioDropboxSend, false)
    override val mobileDataAllowed: Boolean get() = preferences.getBoolean(PreferencesKey.PreparedAudioDropboxMobileData, false)

    fun offerDismissed(bookId: String): Boolean =
        preferences.getStringOrNull(PreferencesKey.PreparedAudioDropboxOfferDismissed)?.split(',')?.contains(bookId) == true

    fun dismissOffer(bookId: String) {
        val all = preferences.getStringOrNull(PreferencesKey.PreparedAudioDropboxOfferDismissed)?.split(',').orEmpty().filter { it.isNotEmpty() }
        if (bookId !in all) preferences.putString(PreferencesKey.PreparedAudioDropboxOfferDismissed, (all + bookId).joinToString(","))
    }

    fun setSendEnabled(value: Boolean) = preferences.putBoolean(PreferencesKey.PreparedAudioDropboxSend, value)
    fun setMobileDataAllowed(value: Boolean) = preferences.putBoolean(PreferencesKey.PreparedAudioDropboxMobileData, value)

    /** Emits (sharing on, mobile data on) now and whenever either changes; the sender sweeps when it turns on or widens. */
    fun changes(): Flow<Pair<Boolean, Boolean>> = combine(
        preferences.observeBoolean(PreferencesKey.PreparedAudioDropboxSend, false),
        preferences.observeBoolean(PreferencesKey.PreparedAudioDropboxMobileData, false),
        // A finished Dropbox sign-in (also a re-consent) counts up, so the sender resumes and sweeps.
        preferences.observeStringOrNull(PreferencesKey.PreparedAudioDropboxSignIns),
    ) { send, mobile, _ -> send to mobile }
}

/** What the backup core needs to also send to Dropbox; null on platforms that do not (yet). */
internal class DropboxPreparedSendWiring(
    val sink: DropboxPreparedSink,
    val books: DropboxSendBooks,
    val settings: PreferencesDropboxSendSettings,
    /** Receiving: the same Dropbox, read side. */
    val source: DropboxPreparedSource? = null,
    val receiveBooks: DropboxReceiveBooks? = null,
    /** Who is signed in and whether the token can save; the screens turn it into the offer. */
    val access: suspend () -> com.retro99.reader.ui.reader.DropboxAccessInfo = { com.retro99.reader.ui.reader.DropboxAccessInfo() },
)
