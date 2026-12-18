package com.retro99.database.api.cloudfiles

data class CloudContentNoticeEntity(
    val id: String,
    val libraryBookId: String,
    val outcome: String,
    val createdAt: String,
    val revision: Long,
)
