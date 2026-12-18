package com.retro99.cloudaccount.domain.model

import kotlinx.serialization.Serializable

data class PendingCloudAuthentication(
    val localProfileId: String,
    val cloudUserId: String?,
    val email: String?,
    val createdAt: Long,
)

@Serializable
data class PendingCloudTermsAcceptance(
    val localProfileId: String,
    val email: String,
    val termsVersion: String,
    val deviceAcceptedAt: String,
)
