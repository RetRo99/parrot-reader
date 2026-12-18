package com.retro99.reader.ui.playback

import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update

/**
 * Who set the iPhone's one shared lock screen last (NowPlayingInfo.swift serves read aloud and the
 * audiobook player alike). Only that owner may clear it or update it: a read aloud teardown must not
 * strip the controls of an audiobook that took the lock screen after it (QA-BUG-1206).
 *
 * Callers are on the main thread today, but this is a process-wide singleton, so the state is atomic
 * rather than relying on that (a compare-and-set release cannot clear a lock screen a racing claim took).
 */
class NowPlayingOwnership {
    enum class Owner { READ_ALOUD, AUDIOBOOK, MEDIA_OVERLAY }

    private val owner = atomic<Owner?>(null)
    private val sessionUsers = atomic(emptySet<Owner>())
    private val resumers = atomic(emptyMap<Owner, () -> Unit>())

    /** [who] has set the lock screen's media and commands; it is the owner from now on. */
    fun claim(who: Owner) {
        owner.value = who
    }

    /** [who] takes the lock screen only if nobody has it now: what a queued hand-back resumer must use. */
    fun claimIfFree(who: Owner): Boolean = owner.compareAndSet(null, who)

    fun owns(who: Owner): Boolean = owner.value == who

    /** True when [who] owned the lock screen, which it now gives up: the caller clears it. */
    fun release(who: Owner): Boolean = owner.compareAndSet(who, null)

    /** [resume] puts [who]'s lock screen back up if it is still playing; it claims the ownership itself. */
    fun onRegain(who: Owner, resume: () -> Unit) {
        resumers.update { it + (who to resume) }
    }

    /** After [from] cleared the lock screen: the other player, if it is still playing, takes it back (QA-BUG-1206). */
    fun handBack(from: Owner) {
        resumers.value.entries.firstOrNull { it.key != from }?.value?.invoke()
    }

    /** [who] is using the shared audio session (QA-BUG-1209). */
    fun beginSessionUse(who: Owner) {
        sessionUsers.update { it + who }
    }

    fun endSessionUse(who: Owner) {
        sessionUsers.update { it - who }
    }

    /** True while a player other than [who] is using the shared audio session, which [who] must not switch off. */
    fun sessionUsedByOther(who: Owner): Boolean = sessionUsers.value.any { it != who }

    companion object {
        val shared = NowPlayingOwnership()
    }
}
