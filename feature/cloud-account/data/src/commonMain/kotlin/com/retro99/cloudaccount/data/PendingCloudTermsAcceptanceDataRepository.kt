package com.retro99.cloudaccount.data

import com.retro99.cloudaccount.domain.PendingCloudTermsAcceptanceRepository
import com.retro99.cloudaccount.domain.model.PendingCloudTermsAcceptance
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [PendingCloudTermsAcceptanceRepository::class])
class PendingCloudTermsAcceptanceDataRepository(
    @Provided private val preferences: Preferences,
) : PendingCloudTermsAcceptanceRepository {
    override suspend fun get(localProfileId: String): PendingCloudTermsAcceptance? =
        preferences.getObject(PreferencesKey.PendingCloudTermsAcceptance(localProfileId))

    override suspend fun save(acceptance: PendingCloudTermsAcceptance) {
        preferences.putObject(PreferencesKey.PendingCloudTermsAcceptance(acceptance.localProfileId), acceptance)
    }

    override suspend fun clear(localProfileId: String) {
        preferences.remove(PreferencesKey.PendingCloudTermsAcceptance(localProfileId))
    }
}
