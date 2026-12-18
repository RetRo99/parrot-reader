package com.retro99.cloudaccount.domain

/**
 * Asks the server whether Parrot Cloud is taking new accounts (get_cloud_signup_open). Used when a sign-up
 * or a first Google sign-in fails without saying why, so a closed door is told apart from any other failure.
 */
interface CloudSignUpStatus {
    /** True only when the server answered that sign-up is closed; any failure to ask is false. Never throws except for cancellation. */
    suspend fun isClosed(): Boolean
}
