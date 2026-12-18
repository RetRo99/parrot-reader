package com.retro99.cloudaccount.domain

/** "Forgot password?": the reset email, and the new password set from its link. */
interface CloudPasswordResetRepository {
    /** Asks the server to email a reset link. Returns for any answer, so it never tells whether the address has an account. */
    suspend fun requestReset(email: String)

    /** Sets [password] with the access token the reset link brought. Signs nothing in. */
    suspend fun setNewPassword(recoveryToken: String, password: String)
}
