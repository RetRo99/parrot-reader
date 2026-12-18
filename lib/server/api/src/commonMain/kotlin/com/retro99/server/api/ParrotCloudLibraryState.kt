package com.retro99.server.api

import kotlinx.coroutines.flow.Flow

/** Whether the current profile has an active Parrot Cloud account. */
interface ParrotCloudLibraryState {
    /** Whether Parrot Cloud is active; null while the signed-in account is still being restored. */
    fun observeIsActive(): Flow<Boolean?>
}
