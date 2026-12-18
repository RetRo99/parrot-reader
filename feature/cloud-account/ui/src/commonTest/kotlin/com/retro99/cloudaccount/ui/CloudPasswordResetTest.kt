package com.retro99.cloudaccount.ui

import com.retro99.cloudaccount.domain.CloudAccountException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import com.retro99.translations.StringRes
import resources.translations.*

class CloudPasswordResetTest {
    @Test
    fun `a closed sign-up shows the closed message`() {
        assertEquals(CloudAccountError.SignUpClosed, CloudAccountException.SignUpClosed(Exception()).toCloudAccountError())
    }

    @Test
    fun `other refusals keep their messages`() {
        assertEquals(CloudAccountError.WeakPassword, CloudAccountException.WeakPassword(Exception()).toCloudAccountError())
        assertEquals(CloudAccountError.EmailAlreadyRegistered, CloudAccountException.EmailAlreadyRegistered(Exception()).toCloudAccountError())
        assertEquals(CloudAccountError.Generic, IllegalArgumentException("unexpected").toCloudAccountError())
    }

    @Test
    fun `a reset request sends the trimmed address`() = runTest {
        var sent: String? = null
        assertEquals(PasswordResetOutcome.Sent, requestCloudPasswordReset(" reader@example.com ") { sent = it })
        assertEquals("reader@example.com", sent)
    }

    @Test
    fun `any answer from the server says the same`() = runTest {
        assertEquals(PasswordResetOutcome.Sent, requestCloudPasswordReset("a@example.com") { throw IllegalStateException("422") })
        assertEquals(PasswordResetOutcome.Sent, requestCloudPasswordReset("a@example.com") { throw CloudAccountException.InvalidCredentials(Exception()) })
    }

    @Test
    fun `only a network failure is shown`() = runTest {
        assertEquals(PasswordResetOutcome.Offline, requestCloudPasswordReset("a@example.com") { throw CloudAccountException.NetworkUnavailable(Exception()) })
    }

    @Test
    fun `a new password needs six characters and the same twice`() {
        assertEquals(NewPasswordProblem.TooShort, newPasswordProblem("abc12", "abc12"))
        assertEquals(NewPasswordProblem.Mismatch, newPasswordProblem("abcdef", "abcdeg"))
        assertNull(newPasswordProblem("abcdef", "abcdef"))
        assertEquals(NewPasswordProblem.TooShort, newPasswordProblem("", ""))
    }

    @Test
    fun `a failed save is told by its cause`() {
        val cause = Exception()
        assertEquals(StringRes.parrot_cloud_new_password_expired, newPasswordFailure(CloudAccountException.RecoveryLinkExpired(cause)))
        assertEquals(StringRes.parrot_cloud_new_password_same, newPasswordFailure(CloudAccountException.SamePassword(cause)))
        assertEquals(StringRes.parrot_cloud_weak_password, newPasswordFailure(CloudAccountException.WeakPassword(cause)))
        assertEquals(StringRes.parrot_cloud_offline_sign_in, newPasswordFailure(CloudAccountException.NetworkUnavailable(cause)))
        assertEquals(StringRes.cloud_account_generic_error, newPasswordFailure(IllegalStateException("500")))
    }
}
