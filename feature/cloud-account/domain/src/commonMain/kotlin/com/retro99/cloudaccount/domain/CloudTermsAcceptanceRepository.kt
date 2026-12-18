package com.retro99.cloudaccount.domain

interface CloudTermsAcceptanceRepository {
    suspend fun record(termsVersion: String, deviceAcceptedAt: String)
}
