package com.retro99.reader.domain.usecase

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PositionChoiceKeys
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.domain.model.PositionDomainModel
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * The answer to "which position?", kept per book and server in this device's preferences for
 * the pair of places it was given for, whichever side was picked and whether or not the outbox
 * entry was delivered. A new place on either side is a different pair and is offered again.
 */
@Factory
class PositionChoiceStore(@Provided private val preferences: Preferences) {
    fun remember(serverId: String, bookUuid: String, local: PositionDomainModel, remote: PositionDomainModel) =
        PositionChoiceKeys.put(preferences, serverId, bookUuid, signature(local, remote))

    fun isRemembered(serverId: String, bookUuid: String, local: PositionDomainModel, remote: PositionDomainModel): Boolean =
        preferences.getStringOrNull(PreferencesKey.PositionChoice(serverId, bookUuid)) == signature(local, remote)

    // This device's side is its place only: choosing rewrites its timestamp and generation. The
    // other side also carries its reading time and revision, as the outbox check always did.
    private fun signature(local: PositionDomainModel, remote: PositionDomainModel) =
        "${place(local)}#${place(remote)}|${remote.timestamp}|${remote.remoteRevision}"

    private fun place(p: PositionDomainModel) = listOf(
        p.locatorHref, p.locatorType, p.locatorTarget, p.cssSelector, p.audioTimestampMs,
        p.chapterIndex, p.progression, p.totalProgression, p.bookTimeMs, p.position,
    ).joinToString(",")
}
