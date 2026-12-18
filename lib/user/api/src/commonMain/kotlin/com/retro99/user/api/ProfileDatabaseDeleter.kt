package com.retro99.user.api

/** Deletes a profile's database files. Called only by an explicit profile deletion, after the registry removed it. */
fun interface ProfileDatabaseDeleter {
    suspend fun deleteProfileDatabase(profileId: String)
}
