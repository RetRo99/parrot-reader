package com.retro99.cloudaccount.domain

import com.retro99.cloudaccount.domain.model.PendingCloudTermsAcceptance

interface PendingCloudTermsAcceptanceRepository {
    suspend fun get(localProfileId: String): PendingCloudTermsAcceptance?

    suspend fun save(acceptance: PendingCloudTermsAcceptance)

    suspend fun clear(localProfileId: String)
}
